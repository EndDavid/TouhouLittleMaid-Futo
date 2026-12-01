package com.github.tartaricacid.touhoulittlemaid.debug;
import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.block.multiblock.MultiBlockAltar;
import com.github.tartaricacid.touhoulittlemaid.tileentity.TileEntityAltar;
import com.github.tartaricacid.touhoulittlemaid.util.PosListData;
import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
/**
 * 祭坛「右键放贡品」的服务端自检，只在 {@code -Dfuto.altar.selftest=true} 时装配
 * （见 {@code build.gradle} 的 {@code -PaltarSelftest}）。
 *
 * <h2>它验证什么</h2>
 * <p>玩家手里只有 <b>1</b> 个物品时右键祭坛，贡品必须真的留在祭坛上。
 * 这条曾经是坏的：{@code ItemHandlerHelper.copyStackWithSize} 兼容层多了一个
 * 「数量相同就直接返回原件」的分支，于是「1 个物品」时放进祭坛的那份和玩家手上那份
 * 是<b>同一个 {@link ItemStack} 对象</b>，紧跟着的 {@code shrink(1)} 把它一起清空 ——
 * 贡品凭空消失，且槽位仍然「空」，可以继续反复吞。</p>
 *
 * <p>手里有 2 个以上时数量不同走的是真复制，所以只有「1 个」会中招 ——
 * 这就是玩家说的「未知情况下」。</p>
 */
public final class AltarSingleItemSelfTest {
    /** 等世界完全就绪再动手：SERVER_STARTED 时出生点区块刚被加载。 */
    private static int delayTicks = 20;
    private static boolean done = false;
    private AltarSingleItemSelfTest() {
    }
    public static void init() {
        TouhouLittleMaid.LOGGER.info("[Futo] altar selftest: armed");
        ServerLifecycleEvents.SERVER_STARTED.register(server -> delayTicks = 20);
        ServerTickEvents.END_SERVER_TICK.register(AltarSingleItemSelfTest::tick);
    }
    private static void tick(MinecraftServer server) {
        if (done || --delayTicks > 0) {
            return;
        }
        done = true;
        boolean ok;
        try {
            ok = runChecks(server);
        } catch (Throwable t) {
            // 自检本身崩了也算失败，但要留下堆栈：这里是唯一能看到它的地方
            TouhouLittleMaid.LOGGER.error("[Futo] altar selftest: threw", t);
            ok = false;
        }
        if (ok) {
            TouhouLittleMaid.LOGGER.info("[Futo] altar selftest: PASS");
        } else {
            TouhouLittleMaid.LOGGER.error("[Futo] altar selftest: FAIL");
        }
        server.halt(false);
    }
    private static boolean runChecks(MinecraftServer server) {
        ServerLevel level = server.overworld();
        Direction facing = Direction.SOUTH;
        // 直接把整座祭坛搭出来：build 不校验结构，玩家那边是御币调它，这里直接调
        BlockPos posStart = level
                .getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, level.getSharedSpawnPos())
                .offset(8, 0, 8);
        MultiBlockAltar altarType = new MultiBlockAltar();
        StructureTemplate template = altarType.getTemplate(level, facing);
        if (template.getSize().getX() <= 0) {
            TouhouLittleMaid.LOGGER.error("[Futo] altar selftest: structure altar_south did not load");
            return false;
        }
        altarType.build(level, posStart, facing, template);
        // 建完之后把这座祭坛的所有方块实体都收出来（结构尺寸由模板给，多扫一圈留余量）
        List<TileEntityAltar> altars = new ArrayList<>();
        for (int x = -1; x <= template.getSize().getX() + 1; x++) {
            for (int y = -1; y <= template.getSize().getY() + 1; y++) {
                for (int z = -1; z <= template.getSize().getZ() + 1; z++) {
                    BlockEntity te = level.getBlockEntity(posStart.offset(x, y, z));
                    if (te instanceof TileEntityAltar altarTe) {
                        altars.add(altarTe);
                    }
                }
            }
        }
        if (altars.isEmpty()) {
            TouhouLittleMaid.LOGGER.error("[Futo] altar selftest: structure built no altar block entity");
            return false;
        }
        PosListData placeables = altars.get(0).getCanPlaceItemPosList();
        TouhouLittleMaid.LOGGER.info("[Futo] altar selftest: altar blocks={} placeable={}",
                altars.size(), placeables.getData().size());
        if (placeables.getData().isEmpty()) {
            TouhouLittleMaid.LOGGER.error("[Futo] altar selftest: no position accepts a plate item");
            return false;
        }
        ServerPlayer player = silentPlayer(server, level);
        BlockPos placePos = placeables.getData().get(0);
        TileEntityAltar target = (TileEntityAltar) level.getBlockEntity(placePos);
        boolean ok = true;
        try {
            // 1 个就是坏掉的那一种；2 / 16 是回归对照（数量不同走真复制）
            ok &= put(level, player, target, placePos, 1);
            ok &= put(level, player, target, placePos, 2);
            ok &= put(level, player, target, placePos, 16);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            for (TileEntityAltar altar : altars) {
                altar.handler.setStackInSlot(0, ItemStack.EMPTY);
            }
        }
        return ok;
    }
    /**
     * 手持 {@code held} 个泥土右键一次，断言：手上少 1 个、祭坛上多 1 个。
     */
    private static boolean put(ServerLevel level, ServerPlayer player, TileEntityAltar altar,
                               BlockPos pos, int held) {
        altar.handler.setStackInSlot(0, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT, held));
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        InteractionResult result = level.getBlockState(pos).use(level, player, InteractionHand.MAIN_HAND, hit);
        ItemStack stored = altar.handler.getStackInSlot(0);
        int leftInHand = player.getMainHandItem().getCount();
        boolean ok = result.consumesAction()
                && stored.getItem() == Items.DIRT && stored.getCount() == 1
                && leftInHand == held - 1;
        TouhouLittleMaid.LOGGER.info("[Futo] altar selftest [held x{}]: use={} stored={} hand={} -> {}",
                held, result, stored.isEmpty() ? "EMPTY" : stored.getCount() + "x item", leftInHand,
                ok ? "ok" : "NOT ok");
        return ok;
    }
    /** 造一个「发包但没人收」的玩家（与零食柜自检同款，界面包不会真的走网络）。 */
    private static ServerPlayer silentPlayer(MinecraftServer server, ServerLevel level) {
        GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes("futo-altar-selftest".getBytes()),
                "[Futo Altar Selftest]");
        ServerPlayer player = new ServerPlayer(server, level, profile);
        player.connection = new ServerGamePacketListenerImpl(server,
                new Connection(PacketFlow.CLIENTBOUND), player) {
            @Override
            public void send(Packet<?> packet) {
            }
        };
        return player;
    }
}
