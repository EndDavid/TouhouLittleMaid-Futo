package com.github.tartaricacid.touhoulittlemaid.debug;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom;
import com.github.tartaricacid.touhoulittlemaid.init.InitEntities;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
/**
 * 扫帚「放在地上会一直不停产生脚步声」的服务端自检，仅
 * {@code -Dfuto.broom.selftest=true} 时装配（见 {@code build.gradle} 的 {@code -PbroomSelftest}）。
 *
 * <h2>为什么直接驱动 {@code Entity#move}</h2>
 * <p>1.18.2 的脚步声就在 {@code Entity#move} 里：</p>
 * <pre>
 * emission = getMovementEmission();
 * if (!emission.emitsAnything()) goto end;      // 没有任何发声意愿 -> 整段跳过
 * walkDist += |实际位移| * 0.6;            // 与脚步声同一个分支
 * if (moveDist &gt; nextStep &amp;&amp; !脚下方块.isAir()) playStepSound(...);
 * </pre>
 * <p>所以「推一步看 {@link net.minecraft.world.entity.Entity#walkDist} 长不长」就等价于
 * 「脚步声有没有响」，而且不需要真的把声音播出去。</p>
 *
 * <h2>为什么不靠「摆着不动」来验</h2>
 * <p>静止的扫帚压根不累积位移，所以它本来就不会响 —— 问题只在「有位移」时才暴露。
 * 而真正在动的那一侧是客户端：1.18.2 的
 * {@code Entity#isControlledByLocalInstance()} 在有玩家乘客时只认本地玩家，
 * 服务端那一份被 {@code travel} 直接 {@code return} 掉了。所以这里直接调
 * {@code move} 模拟那几次位移，走的是与客户端完全相同的代码路径。</p>
 */
public final class BroomSoundSelfTest {
    private static final int SETTLE_TICKS = 20;
    private static final int PARK_TICKS = 60;
    /** 每次 {@code move} 的水平位移（格）。 */
    private static final double STEP_LENGTH = 0.2D;
    private static final int STEP_COUNT = 20;
    private static int delay = SETTLE_TICKS;
    private static int parked = 0;
    private static EntityBroom broom;
    private static float walkDistParkedAt;
    private BroomSoundSelfTest() {
    }
    public static void init() {
        TouhouLittleMaid.LOGGER.info("[Futo] broom selftest: armed");
        ServerLifecycleEvents.SERVER_STARTED.register(server -> delay = SETTLE_TICKS);
        ServerTickEvents.END_SERVER_TICK.register(BroomSoundSelfTest::tick);
    }
    private static void tick(MinecraftServer server) {
        if (delay > 0) {
            if (--delay == 0) {
                spawn(server);
            }
            return;
        }
        if (broom == null || !broom.isAlive()) {
            finish(server, false, "broom disappeared");
            return;
        }
        if (++parked < PARK_TICKS) {
            return;
        }
        runChecks(server);
    }
    private static void runChecks(MinecraftServer server) {
        boolean ok = true;
        // 1) 它压根就不该有「发声意愿」：扫帚是一件道具，不是生物
        boolean emissionOk = !broom.getMovementEmission().emitsSounds();
        ok &= emissionOk;
        TouhouLittleMaid.LOGGER.info("[Futo] broom selftest [emission]: {} (sounds={}) -> {}",
                broom.getMovementEmission(), broom.getMovementEmission().emitsSounds(),
                emissionOk ? "ok" : "NOT ok");
        // 2) 静止的扫帚不该累积位移
        float parkedDelta = broom.walkDist - walkDistParkedAt;
        boolean parkedOk = parkedDelta == 0.0F;
        ok &= parkedOk;
        TouhouLittleMaid.LOGGER.info("[Futo] broom selftest [parked {} ticks]: walkDist +{} -> {}",
                PARK_TICKS, String.format("%.5f", parkedDelta), parkedOk ? "ok" : "NOT ok");
        // 3) 移动的扫帚也不该 —— 这正是骑着它贴地飞时听到的那一连串脚步声
        float before = broom.walkDist;
        for (int i = 0; i < STEP_COUNT; i++) {
            broom.move(MoverType.SELF, new Vec3(STEP_LENGTH, 0, 0));
        }
        float movedDelta = broom.walkDist - before;
        boolean movedOk = movedDelta == 0.0F;
        ok &= movedOk;
        TouhouLittleMaid.LOGGER.info("[Futo] broom selftest [moved {}x{} blocks]: walkDist +{} -> {}",
                STEP_COUNT, STEP_LENGTH, String.format("%.5f", movedDelta), movedOk ? "ok" : "NOT ok");
        finish(server, ok, String.format("emission=%s parked=+%.5f moved=+%.5f",
                broom.getMovementEmission(), parkedDelta, movedDelta));
    }
    private static void spawn(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos base = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                level.getSharedSpawnPos()).offset(3, 0, 3);
        // 铺一条石板路：脚下方块必须不是空气，否则脚步声本身也不会响
        for (int dx = -1; dx <= STEP_COUNT + 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlockAndUpdate(base.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(base.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
            }
        }
        broom = InitEntities.BROOM.create(level);
        if (broom == null) {
            finish(server, false, "could not create broom entity");
            return;
        }
        broom.moveTo(base.getX() + 0.5, base.getY(), base.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(broom);
        walkDistParkedAt = broom.walkDist;
        TouhouLittleMaid.LOGGER.info("[Futo] broom selftest: placed at {} (y={}), walkDist0={}",
                base, String.format("%.5f", broom.getY()), walkDistParkedAt);
    }
    private static void finish(MinecraftServer server, boolean ok, String detail) {
        if (ok) {
            TouhouLittleMaid.LOGGER.info("[Futo] broom selftest: PASS ({})", detail);
        } else {
            TouhouLittleMaid.LOGGER.error("[Futo] broom selftest: FAIL ({})", detail);
        }
        broom = null;
        server.halt(false);
    }
}
