package com.github.tartaricacid.touhoulittlemaid.debug;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
/**
 * 调查「yuushya 的不完整方块指示框与模型对不上」的临时探针，仅
 * {@code -Dfuto.yuushya.probe=true} 时装配（见 build.gradle 的 {@code -PyuushyaProbe}）。
 *
 * <h2>为什么必须先查表、再查形状</h2>
 * <p>yuushya 的 {@code BlockWithClassType#getShape} 是「查不到就现场补」的：</p>
 * <pre>
 * if (!cache.containsKey(state)) {
 *     if (!GLOBAL.containsKey(Block.getId(state))) readCollisionToVoxelShape(cache, block, id);
 *     VoxelShape shape = GLOBAL.getOrDefault(Block.getId(state), Shapes.block());  // ← 兜底是整个方块
 *     cache.put(state, shape);                                                     // ← 而且永久缓存
 * }
 * </pre>
 * <p>也就是说：<b>只要有一次在「表还没填好」的时候问过形状，这个状态就会永久拿到整方块包围盒</b>，
 * 之后再也不会纠正。上一版探针一上来就对每个状态调 {@code getShape}，等于自己把缺口补平了，
 * 于是打印出的永远是「看起来正确」的结果。这里先把 {@code GLOBAL} 的键扫一遍，再谈形状。</p>
 */
public final class YuushyaShapeProbe {
    private static final String MOD_ID = "yuushya";
    private static final int SETTLE_TICKS = 20;
    private static final int TOP_OFFENDERS = 25;
    private static final String[] DETAIL_KEYS = {"modern_lamp_1", "side_slab_acacia_planks", "half_side_slab_acacia_planks"};
    private static final int DETAIL_LIMIT = 12;
    private static int delay = SETTLE_TICKS;
    private static boolean done = false;
    private YuushyaShapeProbe() {
    }
    public static void init() {
        TouhouLittleMaid.LOGGER.info("[Probe] yuushya shape probe: armed");
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            delay = SETTLE_TICKS;
            done = false;
        });
        ServerTickEvents.END_SERVER_TICK.register(YuushyaShapeProbe::tick);
    }
    private static void tick(MinecraftServer server) {
        if (done || --delay > 0) {
            return;
        }
        done = true;
        try {
            run(server);
        } catch (Throwable t) {
            TouhouLittleMaid.LOGGER.error("[Probe] yuushya shape probe failed", t);
        }
        server.halt(false);
    }
    private static void run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        int mapSize = globalMapSize();
        TouhouLittleMaid.LOGGER.info("[Probe] GLOBAL shape map size = {}", mapSize);
        List<Block> blocks = new ArrayList<>();
        for (ResourceLocation id : Registry.BLOCK.keySet()) {
            if (MOD_ID.equals(id.getNamespace())) {
                blocks.add(Registry.BLOCK.get(id));
            }
        }
        int total = 0;
        int missing = 0;
        int negativeId = 0;
        Map<String, int[]> byBlock = new LinkedHashMap<>();
        for (Block block : blocks) {
            String name = Registry.BLOCK.getKey(block).toString();
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                total++;
                int id = Block.getId(state);
                if (id < 0) {
                    negativeId++;
                }
                if (!globalMapHas(id)) {
                    missing++;
                    byBlock.computeIfAbsent(name, k -> new int[2])[0]++;
                }
            }
            byBlock.computeIfAbsent(name, k -> new int[2])[1] = block.getStateDefinition().getPossibleStates().size();
        }
        TouhouLittleMaid.LOGGER.info("[Probe] yuushya blocks={} states={} missingInTable={} negativeId={}",
                blocks.size(), total, missing, negativeId);
        List<Map.Entry<String, int[]>> offenders = new ArrayList<>(byBlock.entrySet());
        offenders.removeIf(e -> e.getValue()[0] == 0);
        offenders.sort((a, b) -> Integer.compare(b.getValue()[0], a.getValue()[0]));
        TouhouLittleMaid.LOGGER.info("[Probe] blocks with uncovered states = {}", offenders.size());
        for (int i = 0; i < Math.min(TOP_OFFENDERS, offenders.size()); i++) {
            Map.Entry<String, int[]> e = offenders.get(i);
            TouhouLittleMaid.LOGGER.info("[Probe]   {}/{} states uncovered  ({})",
                    e.getValue()[0], e.getValue()[1], e.getKey());
        }
        TouhouLittleMaid.LOGGER.info("[Probe] GLOBAL shape map size after scan = {}", globalMapSize());
        for (String key : DETAIL_KEYS) {
            dump(level, key);
        }
    }
    private static void dump(ServerLevel level, String key) {
        for (ResourceLocation id : Registry.BLOCK.keySet()) {
            if (!MOD_ID.equals(id.getNamespace()) || !id.getPath().contains(key)) {
                continue;
            }
            Block block = Registry.BLOCK.get(id);
            TouhouLittleMaid.LOGGER.info("[Probe] --- {}", id);
            int printed = 0;
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (printed++ >= DETAIL_LIMIT) {
                    break;
                }
                int stateId = Block.getId(state);
                VoxelShape shape = state.getShape(level, BlockPos.ZERO);
                TouhouLittleMaid.LOGGER.info("[Probe]   id={} inTable={} {} -> {}", stateId, globalMapHas(stateId),
                        state, fmt(shape.toAabbs()));
            }
            return;
        }
        TouhouLittleMaid.LOGGER.info("[Probe] --- no block matched '{}'", key);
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
    private static int globalMapSize() {
        Object map = globalMap();
        return map instanceof Map<?, ?> m ? m.size() : -1;
    }
    private static boolean globalMapHas(int id) {
        Object map = globalMap();
        return map instanceof Map<?, ?> m && m.containsKey(id);
    }
    /** 反射读 yuushya 那张按全局方块状态 id 索引的静态形状表，避免编译期依赖。 */
    private static Object globalMap() {
        try {
            Class<?> factory = Class.forName("com.yuushya.block.YuushyaBlockFactory");
            return factory.getMethod("getYuushyaVoxelShapes").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
