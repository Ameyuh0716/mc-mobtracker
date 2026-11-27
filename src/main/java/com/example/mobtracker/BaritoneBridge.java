package com.example.mobtracker;

import net.minecraft.entity.Entity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
        try {
            Class<?> apiClass = Class.forName("baritone.api.BaritoneAPI");
            Object settings = apiClass.getMethod("getSettings").invoke(null);
            if (settings == null) {
                return false;
            }
            Object setting = null;
            try {
                setting = settings.getClass().getField("freelook").get(settings);
            } catch (NoSuchFieldException e1) {
                try {
                    setting = settings.getClass().getField("freeLook").get(settings);
                } catch (NoSuchFieldException ignored) {
                }
            }
            if (setting == null) {
                return false;
            }
            Object value = setting.getClass().getField("value").get(setting);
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
}
