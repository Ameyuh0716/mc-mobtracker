package com.example.mobtracker;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.Predicate;

/**
 * 通过反射调用 Baritone 官方 API，让 Baritone 用它成熟的 A* 寻路去跟随实体。
 *
 * 为什么不直接编译依赖 Baritone：
 * 1. 保持本 Mod 在没有 Baritone 的客户端里也能正常加载（软依赖）
 * 2. 不同客户端内置的 Baritone 版本/混淆不同，反射 + 接口名最稳
 *
 * 关键点：用 IFollowProcess.follow(Predicate) 传实体谓词，而不是 follow entity <id> 命令。
 * 后者会走 EntityClassById.get()，也就是报 NoSuchFieldError: field_191308_b 的坏掉代码路径；
 * 谓词版本完全绕开实体名解析，只用 Baritone 的寻路。
 */
public final class BaritoneBridge {
    private static final Logger LOG = LogManager.getLogger("MobTracker-Baritone");

    private static Object followProcess = null;
    private static Method followMethod = null;   // follow(Predicate)
    private static Method cancelMethod = null;   // cancel()
    private static Method isActiveMethod = null; // isActive()
    private static boolean initialized = false;
    private static boolean available = false;

    /** PathingBehavior 的兜底取消：follow cancel 有时会留下路径/输入覆盖 */
    private static boolean pathingResolved = false;
    private static Object pathingBehavior = null;
    private static Method pathingCancelMethod = null;

    // ---- goto（回锚点用）：ICustomGoalProcess.setGoalAndPath(Goal) ----
    /** 懒解析：goto 相关类不存在时不影响 follow 可用性 */
    private static boolean goToResolved = false;
    private static boolean goToAvailable = false;
    private static Object customGoalProcess = null;
    private static Method setGoalAndPathMethod = null; // setGoalAndPath(Goal)
    private static Method setGoalMethod = null;       // 老版本没有 setGoalAndPath 时用
    private static Method pathMethod = null;          // 配合 setGoal 的 path()
    private static Method lostControlMethod = null;   // IBaritoneProcess.onLostControl()
    private static Constructor<?> goalNearCtorInt = null;  // GoalNear(int,int,int,int)
    private static Constructor<?> goalNearCtorPos = null;  // GoalNear(BlockPos,int)
    private static Constructor<?> goalPosCtor = null;      // BlockPos(int,int,int)
    private static Constructor<?> goalBlockCtor = null;    // GoalBlock(int,int,int) 兜底

    // freelook 每 tick 都要读，反射结果只解析一次；Setting 对象是单例，value 字段每次读取即可
    private static boolean freelookResolved = false;
    private static Object freelookSetting = null;
    private static java.lang.reflect.Field freelookValueField = null;

    /** 尝试连接 Baritone，返回是否可用。只执行一次。 */
    public static boolean init() {
        if (initialized) {
            return available;
        }
        initialized = true;

        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object provider = apiClass.getMethod("getProvider").invoke(null);
            Object b = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);
            Object fp = b.getClass().getMethod("getFollowProcess").invoke(b);

            // 用接口上的方法签名，避免实现类混淆导致 getMethod 找不到
            Class<?> fpInterface = Class.forName("baritone.api.process.IFollowProcess");
            followMethod = fpInterface.getMethod("follow", Predicate.class);
            cancelMethod = fpInterface.getMethod("cancel");
            isActiveMethod = Class.forName("baritone.api.process.IBaritoneProcess")
                    .getMethod("isActive");

            followProcess = fp;
            available = true;
            LOG.info("[MobTracker] 已接入 Baritone follow API，使用其 A* 寻路跟随目标");
        } catch (Throwable t) {
            available = false;
            LOG.info("[MobTracker] 未检测到可用的 Baritone follow API，使用内置简易跟随："
                    + t.getClass().getSimpleName() + " " + t.getMessage());
        }
        return available;
    }

    public static boolean isAvailable() {
        return init();
    }

    /**
     * 让 Baritone 跟随所有匹配谓词的实体。
     * 注意：只应在"开始跟随"时调用一次；重复调用会重置 Baritone 的寻路状态。
     */
    public static void follow(Predicate<Entity> filter) {
        if (!init()) {
            return;
        }
        try {
            followMethod.invoke(followProcess, filter);
        } catch (Throwable t) {
            LOG.warn("[MobTracker] Baritone follow 调用失败：" + t);
        }
    }

    /** 停止 Baritone 的跟随 */
    public static void cancel() {
        if (!initialized || !available) {
            return;
        }
        try {
            cancelMethod.invoke(followProcess);
        } catch (Throwable t) {
            LOG.warn("[MobTracker] Baritone cancel 调用失败：" + t);
        }
        // follow process 取消后，PathingBehavior 可能还握着一条路径。
        // 紧跟着要么发起 goto（回锚点），要么切内置移动，两种都必须先清干净，
        // 否则残留路径会和新的控制方抢输入。
        cancelPathing();
    }

    /**
     * 反射 IPathingBehavior.cancelEverything()。
     * 老版本 Baritone 没有该接口/方法时静默跳过，不影响主流程。
     */
    private static void cancelPathing() {
        if (!pathingResolved) {
            pathingResolved = true;
            try {
                Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
                Object provider = apiClass.getMethod("getProvider").invoke(null);
                Object baritone = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);
                pathingBehavior = baritone.getClass().getMethod("getPathingBehavior").invoke(baritone);
                Class<?> pbInterface = Class.forName("baritone.api.behavior.IPathingBehavior");
                pathingCancelMethod = pbInterface.getMethod("cancelEverything");
            } catch (Throwable t) {
                pathingBehavior = null;
                pathingCancelMethod = null;
            }
        }
        if (pathingBehavior == null || pathingCancelMethod == null) {
            return;
        }
        try {
            pathingCancelMethod.invoke(pathingBehavior);
        } catch (Throwable t) {
            LOG.warn("[MobTracker] Baritone cancelEverything 调用失败：" + t);
        }
    }

    /** Baritone 的 follow 是否处于激活状态 */
    public static boolean isFollowing() {
        if (!initialized || !available) {
            return false;
        }
        try {
            return (Boolean) isActiveMethod.invoke(followProcess);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- goto：用于“回锚点” ----------------

    /**
     * 反射解析 goto 所需 API。与 follow 分开解析：
     * 老版本 Baritone 没有 ICustomGoalProcess / GoalNear 时只影响回锚点，不影响追怪。
     */
    private static boolean resolveGoTo() {
        if (goToResolved) {
            return goToAvailable;
        }
        goToResolved = true;

        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object provider = apiClass.getMethod("getProvider").invoke(null);
            Object baritone = provider.getClass().getMethod("getPrimaryBaritone").invoke(provider);
            Object cgp = baritone.getClass().getMethod("getCustomGoalProcess").invoke(baritone);

            Class<?> goalClass = Class.forName("baritone.api.pathing.goals.Goal");
            Class<?> cgpInterface = Class.forName("baritone.api.process.ICustomGoalProcess");
            try {
                setGoalAndPathMethod = cgpInterface.getMethod("setGoalAndPath", goalClass);
            } catch (Throwable ignored) {
                // 旧版：setGoal(Goal) + path()
                setGoalMethod = cgpInterface.getMethod("setGoal", goalClass);
                pathMethod = cgpInterface.getMethod("path");
            }

            lostControlMethod = Class.forName("baritone.api.process.IBaritoneProcess")
                    .getMethod("onLostControl");

            // GoalNear 最贴合“回到刷新点附近即可”，构造签名各版本不同，逐个试
            try {
                Class<?> goalNear = Class.forName("baritone.api.pathing.goals.GoalNear");
                try {
                    goalNearCtorInt = goalNear.getConstructor(int.class, int.class, int.class, int.class);
                } catch (Throwable ignored) {
                }
                try {
                    Class<?> blockPos = Class.forName("net.minecraft.util.math.BlockPos");
                    goalNearCtorPos = goalNear.getConstructor(blockPos, int.class);
                    goalPosCtor = blockPos.getConstructor(int.class, int.class, int.class);
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
                // 没有 GoalNear 就退到 GoalBlock（要求站在方块正中，较严格）
                Class<?> goalBlock = Class.forName("baritone.api.pathing.goals.GoalBlock");
                goalBlockCtor = goalBlock.getConstructor(int.class, int.class, int.class);
            }

            boolean hasSetter = setGoalAndPathMethod != null
                    || (setGoalMethod != null && pathMethod != null);
            boolean hasGoal = goalNearCtorInt != null || (goalNearCtorPos != null && goalPosCtor != null)
                    || goalBlockCtor != null;
            if (hasSetter && hasGoal) {
                customGoalProcess = cgp;
                goToAvailable = true;
                LOG.info("[MobTracker] 已接入 Baritone goto API，回锚点使用其 A* 寻路");
            }
        } catch (Throwable t) {
            goToAvailable = false;
            LOG.info("[MobTracker] 未检测到可用的 Baritone goto API，回锚点使用内置直线移动："
                    + t.getClass().getSimpleName() + " " + t.getMessage());
        }
        return goToAvailable;
    }

    /** 是否支持用 Baritone goto 走回锚点 */
    public static boolean supportsGoTo() {
        return supportsGoToInternal();
    }

    private static boolean supportsGoToInternal() {
        if (!init()) {
            return false;
        }
        return resolveGoTo();
    }

    /**
     * 让 Baritone 走到 (x,y,z) 附近，range 为“多少格内算到达”。
     * 返回 false 表示没能发起（调用方应退回内置移动）。
     *
     * 注意：调用前必须先 cancel 掉 follow，否则两个 process 会互相抢路径。
     */
    public static boolean goTo(double x, double y, double z, int range) {
        if (!supportsGoToInternal()) {
            return false;
        }
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y);
        int bz = (int) Math.floor(z);
        int r = Math.max(1, range);
        try {
            Object goal = buildGoal(bx, by, bz, r);
            if (goal == null) {
                return false;
            }
            if (setGoalAndPathMethod != null) {
                setGoalAndPathMethod.invoke(customGoalProcess, goal);
            } else {
                setGoalMethod.invoke(customGoalProcess, goal);
                pathMethod.invoke(customGoalProcess);
            }
            return true;
        } catch (Throwable t) {
            LOG.warn("[MobTracker] Baritone goto 调用失败：" + t);
            return false;
        }
    }

    private static Object buildGoal(int x, int y, int z, int range) throws Exception {
        if (goalNearCtorInt != null) {
            return goalNearCtorInt.newInstance(x, y, z, range);
        }
        if (goalNearCtorPos != null && goalPosCtor != null) {
            Object pos = goalPosCtor.newInstance(x, y, z);
            return goalNearCtorPos.newInstance(pos, range);
        }
        if (goalBlockCtor != null) {
            return goalBlockCtor.newInstance(x, y, z);
        }
        return null;
    }

    /** goto 是否仍在进行中（Baritone 到达或放弃都会变回 false） */
    public static boolean isGoingTo() {
        if (!goToResolved || !goToAvailable || customGoalProcess == null) {
            return false;
        }
        try {
            return (Boolean) isActiveMethod.invoke(customGoalProcess);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 主动结束当前 goto（到达后必须调用，否则 custom goal 会压制随后的 follow） */
    public static void stopGoTo() {
        if (!goToResolved || !goToAvailable || customGoalProcess == null) {
            return;
        }
        try {
            lostControlMethod.invoke(customGoalProcess);
        } catch (Throwable ignored) {
        }
        cancelPathing();
    }

    /**
     * 读取 Baritone 的 freelook 设置。
     *
     * freelook=true 表示“寻路时不接管视角”，但 Baritone 只会把这个意愿用在它自己的
     * 路径上。水下跟随走的是本 Mod 的内置跟随，Baritone 完全不参与，所以必须在这里
     * 主动读出来，让内置跟随也遵守同一个意愿。
     *
     * 反射路径：BaritoneAPI.getSettings().freelook.value （Setting<Boolean>.value 是 public 字段）。
     * 字段名各版本可能是 freelook / freeLook，两种都试；读不到就返回 false（保持旧的锁定视角行为）。
     */
    public static boolean isFreelook() {
        if (!init()) {
            return false;
        }
        // 旧实现每 tick 都走 Class.forName + getMethod + getField + invoke，
        // 20Hz 下持续产生反射元数据数组，是长期运行后掉帧的一个稳定来源。
        if (!freelookResolved) {
            freelookResolved = true;
            try {
                Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
                Object settings = apiClass.getMethod("getSettings").invoke(null);
                if (settings != null) {
                    Object setting = null;
                    try {
                        setting = settings.getClass().getField("freelook").get(settings);
                    } catch (NoSuchFieldException e1) {
                        try {
                            setting = settings.getClass().getField("freeLook").get(settings);
                        } catch (NoSuchFieldException ignored) {
                        }
                    }
                    if (setting != null) {
                        freelookSetting = setting;
                        freelookValueField = setting.getClass().getField("value");
                    }
                }
            } catch (Throwable ignored) {
                freelookSetting = null;
                freelookValueField = null;
            }
        }
        if (freelookSetting == null || freelookValueField == null) {
            return false;
        }
        try {
            Object value = freelookValueField.get(freelookSetting);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 构造谓词：交给 Baritone 判断"该追哪些实体"，复用本 Mod 的类型/白名单筛选 */
    public static Predicate<Entity> buildFilter() {
        return new Predicate<Entity>() {
            @Override
            public boolean test(Entity entity) {
                return EntityTracker.matchesConfig(entity);
            }
        };
    }

    /**
     * 锚点模式专用：只认当前锁定的那一只。
     * 这样 Baritone 不会在世界里自己换目标，"当前追踪目标被击杀"才可被准确检测。
     */
    public static Predicate<Entity> buildLockedFilter(final EntityLivingBase target) {
        return new Predicate<Entity>() {
            @Override
            public boolean test(Entity entity) {
                return entity == target && EntityTracker.matchesConfig(entity);
            }
        };
    }
}
