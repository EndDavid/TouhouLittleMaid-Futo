package com.github.tartaricacid.touhoulittlemaid.debug;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.init.InitTags;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.EntityType;

/**
 * {@code maid_vehicle_rotate_blocklist} 标签是否<b>真的被数据包加载</b>了。
 *
 * <p>仅 {@code -Dfuto.vehicle.tag.selftest=true} 时装配（见 {@code build.gradle} 的
 * {@code -PvehicleTagSelftest}）。</p>
 *
 * <h2>为什么需要它</h2>
 * <p>{@code EntityMaid#rideTick} 的修复完全依赖这个标签。而标签是「数据」不是代码：
 * 路径写错（{@code tags/entity_types/} 少个 s）、命名空间写错、JSON 结构不对，
 * <b>都会静默失败</b> —— 运行时 {@code getTag(tag)} 只会返回一个空集合，
 * 表现就是「女仆照样 360° 乱转，而日志里什么都没有」。这类错误编译期查不出来，
 * 只能真的起一次游戏去问注册表。</p>
 *
 * <h2>两组对照</h2>
 * <ul>
 *     <li><b>阴性</b>：{@code touhou_little_maid:maid_vehicle_rotate_blocklist} 必须出现在
 *         实体类型注册表的标签表里 —— 出现在里面就说明 JSON 被解析并绑定过
 *         （哪怕条目因为没装 Create 而全部被跳过，标签本身是存在的）；</li>
 *     <li><b>阳性</b>：{@code EntityType.SKELETON.is(SKELETONS)} 必须为 {@code true}，
 *         证明「{@code EntityType#is(TagKey)} 在这个环境里确实能读到数据包标签」，
 *         排除「整个标签系统都没加载」这种把阴性结论也一起毁掉的情况。</li>
 * </ul>
 */
public final class VehicleTagSelfTest {
    private VehicleTagSelfTest() {
    }

    public static void init() {
        TouhouLittleMaid.LOGGER.info("[Futo] vehicle tag selftest: armed");
        ServerLifecycleEvents.SERVER_STARTED.register(VehicleTagSelfTest::run);
    }

    private static void run(net.minecraft.server.MinecraftServer server) {
        // 阳性对照：原版标签，成员的解析与查询都走同一条路径
        boolean positive = EntityType.SKELETON.is(EntityTypeTags.SKELETONS);

        // 阴性：我们的标签是否出现在注册表的标签名列表里（存在 = JSON 被加载过）
        boolean registered = Registry.ENTITY_TYPE.getTagNames()
                .anyMatch(key -> key.equals(InitTags.MAID_VEHICLE_ROTATE_BLOCKLIST));
        int members = Registry.ENTITY_TYPE.getTag(InitTags.MAID_VEHICLE_ROTATE_BLOCKLIST)
                .map(HolderSet::size).orElse(0);

        // 标签里那两个 id 在注册表里有没有（装了 Create 才为 true，用来解释成员数为什么是 0）
        boolean carriage = containsEntity("create:carriage_contraption");
        boolean seat = containsEntity("create:seat");

        boolean ok = positive && registered;
        TouhouLittleMaid.LOGGER.info("[Futo] vehicle tag selftest: tagRegistered={} members={} "
                        + "positiveControl(SKELETON in SKELETONS)={} "
                        + "create:carriage_contraption={} create:seat={} -> {}",
                registered, members, positive, carriage, seat, ok ? "ok" : "NOT ok");
        if (!ok) {
            TouhouLittleMaid.LOGGER.warn("[Futo] vehicle tag selftest FAILED: tagRegistered={} positiveControl={}"
                            + " -- 当 tagRegistered=false 时，确认 maid_vehicle_rotate_blocklist.json"
                            + " 确实被打进了 jar，且目录名是 tags/entity_types（复数）",
                    registered, positive);
        }
        server.halt(false);
    }

    private static boolean containsEntity(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key != null && Registry.ENTITY_TYPE.containsKey(key);
    }
}
