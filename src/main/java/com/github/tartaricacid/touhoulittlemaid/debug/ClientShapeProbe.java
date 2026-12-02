package com.github.tartaricacid.touhoulittlemaid.debug;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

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
     * 那张 {@code IdMapper} 是 {@code static final}，{@code BlockState} 又没有覆写
     * {@code hashCode}/{@code equals}（均已用 javap 确认），所以同一个状态实例的 id 不可能变。
     * 会变，就只能是下面几件事之一：</p>
     * <ul>
     *     <li>{@code stone} 也跟着变 → 整张 IdMapper 被重排过；</li>
     *     <li>{@code stone} 不变、{@code blkHash} 或 {@code stateHash} 变了 → 同名方块存在两代实例；</li>
     *     <li>哈希都不变而 id 变了 → IdMapper 的哈希桶被并发写坏；</li>
     *     <li>{@code regSize} 在增长 → 运行期还在往 IdMapper 里加映射。</li>
     * </ul>
     */
    private static void logIdentity(BlockState state) {
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        int regSize = -1;
        try {
            Object mapper = Block.class.getField("BLOCK_STATE_REGISTRY").get(null);
            regSize = (int) mapper.getClass().getMethod("size").invoke(mapper);
        } catch (Throwable ignored) {
            // 反射失败就留 -1，不影响其它字段
        }
        Block block = state.getBlock();
        List<BlockState> states = new ArrayList<>(block.getStateDefinition().getPossibleStates());
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (BlockState s : states) {
            int i = Block.getId(s);
            min = Math.min(min, i);
            max = Math.max(max, i);
        }
        TouhouLittleMaid.LOGGER.info(
                "[ProbeC]   id: stone={} regSize={} blkHash={} stateHash={} cls={} states={} idRange={}..{}",
                stone, regSize, System.identityHashCode(block), System.identityHashCode(state),
                block.getClass().getName(), states.size(), min, max);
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

