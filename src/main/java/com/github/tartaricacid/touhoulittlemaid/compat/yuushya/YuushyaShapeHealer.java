package com.github.tartaricacid.touhoulittlemaid.compat.yuushya;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

/**
 * yuushya 的「指示框比模型大一圈 / 错位」的<b>自愈补丁</b>。
 *
 * <h2>它在修什么</h2>
 * <p>yuushya 的轮廓形状是一条与模型无关的独立数据链（详见 {@code docs_dev/05}）：</p>
 * <pre>
 * assets/yuushya/collision/*.json
 *   -&gt; CollisionFileReader.readAllCollision()
 *   -&gt; YuushyaBlockFactory.GLOBAL : Map&lt;Integer, VoxelShape&gt;   // 键是「全局方块状态 id」
 *   -&gt; BlockWithClassType#getShape(...) 的 voxelShapeCache      // 逐状态永久缓存
 * </pre>
 * <p>{@code getShape} 在表里查不到时<b>兜底返回整方块</b>并把结果永久写进 {@code voxelShapeCache}。
 * 于是只要 {@code Block.getId(state)} 在运行期变成了另一个值（实测会从 558263 变成 558093，
 * 差 170，同一个状态实例、同一张 static final 表），GLOBAL 就整体查不到，兜底生效，
 * 该状态从此永远是一个 1×1×1 的框 —— 正是「大一圈、错位」，也是「碰撞箱异常、被拉回」的来源。</p>
 *
 * <h2>为什么可以这样修</h2>
 * <p>两件事都是 yuushya 自己提供的公开入口，不需要改它的代码：</p>
 * <ol>
 *     <li>{@code CollisionFileReader.readAllCollision()} —— 它内部按<b>当前</b>的
 *         {@code Block.getId} 重新铺一遍 GLOBAL，等于把查不到的键全部补回来；</li>
 *     <li>{@code BlockWithClassType} 的私有字段 {@code voxelShapeCache} —— 清掉它，
 *         让被兜底污染的永久缓存重新解析一次。</li>
 * </ol>
 *
 * <h2>为什么是「检测到才修」</h2>
 * <p>正常情况下 id 不会变，无事可做；所以这里只做一件很轻的事：每 40 tick 看一次某个
 * yuushya 方块默认状态的 id，<b>一变就修</b>。这样既不常驻开销，也只在真的出问题时动手。</p>
 *
 * <p>全部动作都在 {@code try/catch Throwable} 里，yuushya 缺席 / 改名 / 字段变化时
 * 只打一条 warn 然后永久停用，绝不影响本体。</p>
 */
public final class YuushyaShapeHealer {
    private static final String MOD_ID = "yuushya";
    private static final String READER = "com.yuushya.collision.CollisionFileReader";
    private static final int CHECK_INTERVAL = 40;

    /** 用来观察 id 是否漂移的方块（yuushya 自有、且带碰撞 json）。 */
    private static final String WATCH = "yuushya:side_slab_a_acacia_blindwall";

    private static int countdown = CHECK_INTERVAL;
    private static int lastId = Integer.MIN_VALUE;
    private static int lastTableSize = -1;
    private static boolean disabled = false;
    private static int healCount = 0;
    /** {@code -Dfuto.yuushya.healtest=true}：启动后强制修一次，用来验证反射入口真的可用。 */
    private static final boolean healTest = Boolean.getBoolean("futo.yuushya.healtest");

    private YuushyaShapeHealer() {
    }

    /** 每 tick 调用（客户端与服务端都会调）；内部自己节流。 */
    public static void tick() {
        if (disabled || !FabricLoader.getInstance().isModLoaded(MOD_ID)) {
            return;
        }
        if (--countdown > 0) {
            return;
        }
        countdown = CHECK_INTERVAL;
        try {
            BlockState state = watchState();
            if (state == null) {
                disabled = true;
                TouhouLittleMaid.LOGGER.info(
                        "[Futo] yuushya shape watch disabled: {} is not registered", WATCH);
                return;
            }
            int id = Block.getId(state);
            if (lastId == Integer.MIN_VALUE) {
                lastId = id;
                lastTableSize = tableSize();
                // 只打一次：用来确认补丁真的挂上了、以及在现场能读到基准 id
                TouhouLittleMaid.LOGGER.info(
                        "[Futo] yuushya shape watch armed: state={} id={} table={} (heal on id change)",
                        state, id, lastTableSize);
                return;
            }
            if (id == lastId) {
                if (healTest && healCount == 0) {
                    // 自测：假装 id 漂过，强制走一次与生产完全相同的修复路径
                    lastId = Integer.MIN_VALUE + 1;
                    TouhouLittleMaid.LOGGER.info("[Futo] yuushya healer self-test: forcing one heal");
                } else {
                    return;
                }
            }
            // id 漂了：GLOBAL 里按旧 id 存的那些条目从此查不到，必须按新 id 重铺。
            TouhouLittleMaid.LOGGER.warn("[Futo] yuushya block state id moved {} -> {} (table {}), "
                    + "re-populating yuushya collision shapes; without this the outline of every "
                    + "affected block stays a full cube", lastId, id, lastTableSize);
            lastId = id;
            heal();
        } catch (Throwable t) {
            disabled = true;
            TouhouLittleMaid.LOGGER.warn("[Futo] yuushya shape healer disabled: {}", t.toString());
        }
    }

    /** 按当前 id 重铺 GLOBAL，并清掉每个 yuushya 方块的逐状态缓存。 */
    private static void heal() {
        try {
            Class.forName(READER).getMethod("readAllCollision").invoke(null);
        } catch (Throwable t) {
            TouhouLittleMaid.LOGGER.warn("[Futo] yuushya readAllCollision failed: {}", t.toString());
        }
        int cleared = clearBlockCaches();
        lastTableSize = tableSize();
        healCount++;
        TouhouLittleMaid.LOGGER.info("[Futo] yuushya shapes healed ({} blocks cleared, table now {}, run #{})",
                cleared, lastTableSize, healCount);
    }

    /** 清掉所有 yuushya 方块的 {@code voxelShapeCache}，让被兜底污染的条目重新解析。 */
    private static int clearBlockCaches() {
        int cleared = 0;
        for (ResourceLocation id : Registry.BLOCK.keySet()) {
            if (!MOD_ID.equals(id.getNamespace())) {
                continue;
            }
            try {
                Block block = Registry.BLOCK.get(id);
                Field field = findField(block.getClass(), "voxelShapeCache");
                if (field == null) {
                    continue;
                }
                field.setAccessible(true);
                Object cache = field.get(block);
                if (cache instanceof Map<?, ?> map && !map.isEmpty()) {
                    map.clear();
                    cleared++;
                }
            } catch (Throwable ignored) {
                // 单个方块失败不影响其它方块
            }
        }
        return cleared;
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // 往父类找
            }
        }
        return null;
    }

    private static BlockState watchState() {
        ResourceLocation key = ResourceLocation.tryParse(WATCH);
        if (key == null || !Registry.BLOCK.containsKey(key)) {
            return null;
        }
        Block block = Registry.BLOCK.get(key);
        List<BlockState> states = List.copyOf(block.getStateDefinition().getPossibleStates());
        return states.isEmpty() ? null : states.get(0);
    }

    private static int tableSize() {
        try {
            Class<?> factory = Class.forName("com.yuushya.block.YuushyaBlockFactory");
            Object map = factory.getMethod("getYuushyaVoxelShapes").invoke(null);
            return map instanceof Map<?, ?> m ? m.size() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }
}

