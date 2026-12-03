package com.github.tartaricacid.touhoulittlemaid.debug;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.IdMapper;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 「yuushya 的指示框和模型对不上」的<b>客户端</b>探针，仅 {@code -Dfuto.shape.probe=true} 时装配。
 *
 * <h2>为什么必须在客户端量</h2>
 * <p>之前所有日志都来自 {@code /tlm shapereport}，而那是在<b>服务端</b>执行的 ——
 * 连远端服务器时，它量的是服务器那一份 {@code YuushyaBlockFactory.GLOBAL}，
 * 而玩家看到的框是<b>客户端</b>那一份。两者是不同 JVM 里的两张静态表，
 * 客户端出错时服务端照样全对，这正是前几轮「数据看起来完美却仍有症状」的原因。</p>
 *
 * <h2>它在看什么</h2>
 * <p>yuushya 的 {@code BlockWithClassType#getShape} 是「查不到就给整方块，然后永久缓存」。
 * 所以只要在某个时刻问过一次形状而表里还没有，这个状态就<b>永远</b>是整方块包围盒。
 * 探针在四个时间点各报一次同一个状态（{@code side_slab_a_acacia_blindwall[facing=north]}，
 * 正确值应为 {@code [0,0,0 -> 1,1,0.5]}），把「什么时候被写坏」钉死在时间轴上：</p>
 * <ul>
 *     <li>{@code boot}：客户端启动、还没进任何世界；</li>
 *     <li>{@code join}：刚连上（单人存档也是这条，只是它背后还多一次 SERVER_STARTED）；</li>
 *     <li>{@code +100t}：进世界 5 秒后，看有没有被后续逻辑改正回来；</li>
 *     <li>{@code leave}：退出世界。</li>
 * </ul>
 */
@Environment(EnvType.CLIENT)
public final class ClientShapeProbe {
    private static final String WATCH_BLOCK = "yuushya:side_slab_a_acacia_blindwall";
    /** 正确形状：北向半砖，z 0~0.5。 */
    private static final AABB EXPECTED = new AABB(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 0.5D);
    private static final int DELAY_TICKS = 100;

    private static int countdown = -1;
    private static int clientTicks = 0;
    private static int lastSize = -1;

    private ClientShapeProbe() {
    }

    public static void init() {
        TouhouLittleMaid.LOGGER.info("[ProbeC] client shape probe: armed");
        report("boot");
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            report("join");
            countdown = DELAY_TICKS;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            countdown = -1;
            report("leave");
        });
        ClientTickEvents.END_CLIENT_TICK.register(ClientShapeProbe::tick);
    }

    private static void tick(Minecraft minecraft) {
        // 盯着 yuushya 那张表「什么时候被填上」—— 这是本次排查唯一的未知量。
        // 它在客户端只由一处填充：YuushyaClient#onInitializeClient 注册的
        // architectury ClientLifecycleEvent.CLIENT_STARTED -> readAllCollision()。
        clientTicks++;
        int size = tableSize();
        if (size != lastSize) {
            TouhouLittleMaid.LOGGER.info("[ProbeC] table size {} -> {} at client tick {} (inWorld={})",
                    lastSize, size, clientTicks, minecraft.level != null);
            lastSize = size;
        }
        if (countdown > 0 && --countdown == 0) {
            report("+" + DELAY_TICKS + "t");
        }
    }
    private static int tableSize() {
        Object table = globalTable();
        return table instanceof Map<?, ?> map ? map.size() : -1;
    }

    private static void report(String phase) {
        if (!FabricLoader.getInstance().isModLoaded("yuushya")) {
            TouhouLittleMaid.LOGGER.info("[ProbeC] {}: yuushya not loaded", phase);
            return;
        }
        Object table = globalTable();
        int size = table instanceof Map<?, ?> map ? map.size() : -1;
        BlockState state = watchState();
        if (state == null) {
            TouhouLittleMaid.LOGGER.info("[ProbeC] {}: table={} blocks={} (watch block missing)",
                    phase, size, Registry.BLOCK.keySet().size());
            return;
        }
        int id = Block.getId(state);
        boolean inTable = table instanceof Map<?, ?> map && map.containsKey(id);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            TouhouLittleMaid.LOGGER.info("[ProbeC] {}: table={} blocks={} stateId={} state={} inTable={} (no level yet)",
                    phase, size, Registry.BLOCK.keySet().size(), id, state, inTable);
            return;
        }
        VoxelShape shape = state.getShape(minecraft.level, BlockPos.ZERO);
        List<AABB> boxes = shape.toAabbs();
        boolean ok = boxes.size() == 1 && same(boxes.get(0), EXPECTED);
        TouhouLittleMaid.LOGGER.info("[ProbeC] {}: table={} blocks={} stateId={} state={} inTable={} shape={} ({})",
                phase, size, Registry.BLOCK.keySet().size(), id, state, inTable, fmt(boxes),
                ok ? "matches model" : "MISMATCH, expected " + fmt(List.of(EXPECTED)));
        logIdentity(state);
    }

    /**
     * 把「同一份数据为什么会有两个 id」收窄成四选一。
     *
     * <p>原版语义下 {@code Block.getId} 就是 {@code BLOCK_STATE_REGISTRY.getId(state)}，
     * {@code IdMapper} 用 {@code Util.identityStrategy()}（{@code System.identityHashCode} + {@code ==}）
     * 做键，{@code tToId} 是一张 open-addressing 表。所以<b>同一个状态实例的 id 本来不可能变</b>。
     * 下面这些字段就是用来判定「到底是哪一条前提被打破了」：</p>
     * <ul>
     *     <li>{@code idA != idB} —— 同一时刻连读两次就不同：那张 open-addressing 表正在被
     *         另一个线程写（{@code Object2IntOpenCustomHashMap} <b>不是</b>线程安全的）；</li>
     *     <li>{@code nextId} 在涨 —— 运行期还有人在往 IdMapper 里 add 新的状态；</li>
     *     <li>{@code slots > 1} —— {@code idToT} 里同一个状态占了多个槽位，即有人对同一个
     *         状态重复调用过 public 的 {@code IdMapper#addMapping(state, otherId)}；</li>
     *     <li>{@code direct != idA} —— {@code Block.getId} 与直接查表结果不一致；</li>
     *     <li>{@code stone} 跟着变 —— 整张表被重排过。</li>
     * </ul>
     *
     * <p>注意：不要按名字反射 {@code Block.BLOCK_STATE_REGISTRY}。正式环境里它被 remap 成
     * intermediary 名，{@code getField("BLOCK_STATE_REGISTRY")} 会抛 {@code NoSuchFieldException}
     * —— 上一版探针的 {@code regSize} 恒为 {@code -1} 就是这个原因，那是<b>无效读数</b>，
     * 不能拿来下「注册表大小没变」的结论。这里改成按<b>字段类型</b>匹配，remap 前后都成立。</p>
     */
    private static void logIdentity(BlockState state) {
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        int idA = Block.getId(state);
        int idB = Block.getId(state);
        Block block = state.getBlock();

        Object mapper = blockStateRegistry();
        int nextId = -1;
        int tSize = -1;
        int iSize = -1;
        int direct = Integer.MIN_VALUE;
        int slots = -1;
        if (mapper != null) {
            for (Field f : mapper.getClass().getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object value = f.get(mapper);
                    if (f.getType() == int.class) {
                        nextId = (Integer) value;
                    } else if (value instanceof Object2IntMap<?> t2i) {
                        tSize = t2i.size();
                        direct = t2i.getInt(state);
                    } else if (value instanceof List<?> i2t) {
                        iSize = i2t.size();
                        int count = 0;
                        for (int i = 0; i < i2t.size(); i++) {
                            if (i2t.get(i) == state) {
                                count++;
                            }
                        }
                        slots = count;
                    }
                } catch (Throwable ignored) {
                    // 单个字段读失败不影响其它字段
                }
            }
        }
        List<BlockState> states = new ArrayList<>(block.getStateDefinition().getPossibleStates());
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (BlockState s : states) {
            int i = Block.getId(s);
            min = Math.min(min, i);
            max = Math.max(max, i);
        }
        TouhouLittleMaid.LOGGER.info(
                "[ProbeC]   id: stone={} idA={} idB={} blockId={} mapperHash={} nextId={} tToId={} idToT={} direct={} slots={} blkHash={} stateHash={} cls={} states={} idRange={}..{}",
                stone, idA, idB, Registry.BLOCK.getId(block),
                mapper == null ? 0 : System.identityHashCode(mapper),
                nextId, tSize, iSize, direct, slots,
                System.identityHashCode(block), System.identityHashCode(state),
                block.getClass().getName(), states.size(), min, max);
    }

    /**
     * 反射取 {@code Block.BLOCK_STATE_REGISTRY}，按<b>字段类型</b>而不是名字匹配，
     * 以避开开发环境（named）与正式环境（intermediary）之间的字段名差异。
     */
    private static Object blockStateRegistry() {
        for (Field f : Block.class.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || !IdMapper.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
                return f.get(null);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static BlockState watchState() {
        Block block = Registry.BLOCK.get(new ResourceLocation(WATCH_BLOCK));
        if (block == null) {
            return null;
        }
        List<BlockState> states = new ArrayList<>(block.getStateDefinition().getPossibleStates());
        for (BlockState state : states) {
            String text = state.toString();
            if (text.contains("facing=north") && text.contains("form=0")) {
                return state;
            }
        }
        return states.isEmpty() ? null : states.get(0);
    }

    private static boolean same(AABB a, AABB b) {
        double eps = 1.0E-4;
        return Math.abs(a.minX - b.minX) < eps && Math.abs(a.minY - b.minY) < eps
                && Math.abs(a.minZ - b.minZ) < eps && Math.abs(a.maxX - b.maxX) < eps
                && Math.abs(a.maxY - b.maxY) < eps && Math.abs(a.maxZ - b.maxZ) < eps;
    }

    private static String fmt(List<AABB> boxes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < boxes.size() && i < 3; i++) {
            AABB b = boxes.get(i);
            sb.append(String.format(Locale.ROOT, "[%.3f,%.3f,%.3f -> %.3f,%.3f,%.3f] ",
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return sb.toString().trim();
    }

    private static Object globalTable() {
        try {
            Class<?> factory = Class.forName("com.yuushya.block.YuushyaBlockFactory");
            return factory.getMethod("getYuushyaVoxelShapes").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}

