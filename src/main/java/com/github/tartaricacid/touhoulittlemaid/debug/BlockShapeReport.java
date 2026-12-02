package com.github.tartaricacid.touhoulittlemaid.debug;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
/**
 * {@code /tlm shapereport}：把准星所指方块的「状态 / 全局方块状态 id / 轮廓形状 / 碰撞形状」
 * 打进日志，用来判断「指示框和模型对不上」到底是形状数据错了，还是渲染错了。
 *
 * <p>判断依据只有三条，从日志里一眼能看出来：</p>
 * <ol>
 *     <li>{@code shape} 与模型明显不符 → 形状数据错（此时再看 {@code --- states of this block ---}
 *         里其它朝向是不是也错，能分清「整体缺失」和「错位一格」）；</li>
 *     <li>{@code shape} 与模型一致，但游戏里框子不对 → 形状没错，问题在渲染侧；</li>
 *     <li>装了 yuushya 时额外打印它那张「全局方块状态 id → 形状」表的大小，以及该方块在不在表里。
 *         yuushya 的形状表按 id 索引，查不到时<b>兜底返回整方块</b>并永久缓存，正是「框子大一圈」的典型成因。</li>
 * </ol>
 *
 * <p>该子命令常驻可用（不像 {@code -Dfuto.yuushya.probe} 那样需要开关）：它不改变任何状态，
 * 只在有玩家执行时读一次数据。</p>
 */
public final class BlockShapeReport {
    private static final double PICK_RANGE = 8.0D;
    private static final int MAX_STATES = 40;
    private BlockShapeReport() {
    }
    public static int report(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Entity entity = source.getEntity();
        if (entity == null) {
            TouhouLittleMaid.LOGGER.info("[Futo] shape report: needs to be run by an entity");
            return 0;
        }
        HitResult hit = entity.pick(PICK_RANGE, 1.0F, false);
        if (!(hit instanceof BlockHitResult blockHit)) {
            TouhouLittleMaid.LOGGER.info("[Futo] shape report: no block within {} blocks", PICK_RANGE);
            return 0;
        }
        BlockPos pos = blockHit.getBlockPos();
        BlockState state = source.getLevel().getBlockState(pos);
        Block block = state.getBlock();
        TouhouLittleMaid.LOGGER.info("[Futo] shape report @ {} (side={})", pos, blockHit.getDirection());
        TouhouLittleMaid.LOGGER.info("[Futo]   state          = {}", state);
        TouhouLittleMaid.LOGGER.info("[Futo]   block          = {}  states={}",
                Registry.BLOCK.getKey(block), block.getStateDefinition().getPossibleStates().size());
        TouhouLittleMaid.LOGGER.info("[Futo]   stateId        = {}", Block.getId(state));
        TouhouLittleMaid.LOGGER.info("[Futo]   shape          = {}", fmt(state.getShape(source.getLevel(), pos)));
        TouhouLittleMaid.LOGGER.info("[Futo]   collisionShape = {}", fmt(state.getCollisionShape(source.getLevel(), pos)));
        TouhouLittleMaid.LOGGER.info("[Futo]   isSolidRender  = {}", state.isSolidRender(source.getLevel(), pos));
        if (!FabricLoader.getInstance().isModLoaded("yuushya")) {
            return 1;
        }
        Object table = yuushyaTable();
        Object collisionMap = yuushyaCollisionMap();
        int tableSize = table instanceof Map<?, ?> m ? m.size() : -1;
        int collisionSize = collisionMap instanceof Map<?, ?> m ? m.size() : -1;
        String key = Registry.BLOCK.getKey(block).toString();
        boolean hasCollisionJson = collisionMap instanceof Map<?, ?> m && m.containsKey(key);
        TouhouLittleMaid.LOGGER.info("[Futo]   yuushya: table={} collisionKeys={} hasCollisionJson={}",
                tableSize, collisionSize, hasCollisionJson);
        List<BlockState> states = new ArrayList<>(block.getStateDefinition().getPossibleStates());
        states.sort(Comparator.comparingInt(Block::getId));
        TouhouLittleMaid.LOGGER.info("[Futo]   --- states of this block ({} total, printing {}) ---",
                states.size(), Math.min(MAX_STATES, states.size()));
        for (int i = 0; i < Math.min(MAX_STATES, states.size()); i++) {
            BlockState s = states.get(i);
            int id = Block.getId(s);
            boolean inTable = table instanceof Map<?, ?> m && m.containsKey(id);
            TouhouLittleMaid.LOGGER.info("[Futo]     id={} inTable={} {} -> {}", id, inTable, s,
                    fmt(s.getShape(source.getLevel(), pos)));
        }
        return 1;
    }
    private static String fmt(VoxelShape shape) {
        List<AABB> boxes = shape.toAabbs();
        if (boxes.isEmpty()) {
            return "empty";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(boxes.size()).append(" box(es) ");
        for (int i = 0; i < boxes.size() && i < 4; i++) {
            AABB b = boxes.get(i);
            sb.append(String.format(Locale.ROOT, "[%.3f,%.3f,%.3f -> %.3f,%.3f,%.3f] ",
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return sb.toString().trim();
    }
    private static Object yuushyaTable() {
        return invokeStatic("com.yuushya.block.YuushyaBlockFactory", "getYuushyaVoxelShapes");
    }
    private static Object yuushyaCollisionMap() {
        return invokeStatic("com.yuushya.collision.CollisionFileReader", "getCollisionMap");
    }
    private static Object invokeStatic(String className, String methodName) {
        try {
            return Class.forName(className).getMethod(methodName).invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
