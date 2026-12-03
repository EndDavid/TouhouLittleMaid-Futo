package com.github.tartaricacid.touhoulittlemaid.init;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

/**
 * 本模组用到的数据包标签，对应上游 {@code datagen/tag/TagEntity}。
 *
 * <p>上游用 Forge 的 {@code EntityTypeTagsProvider} 生成这些 json；本移植版没有 datagen，
 * 因此常量在这里手写，json 直接放在 {@code data/touhou_little_maid/tags/} 下。</p>
 */
public final class InitTags {
    /**
     * 女仆骑乘时<b>不做</b>朝向同步的载具黑名单。
     *
     * <p>{@code EntityMaid#rideTick} 会让女仆的头/身朝向跟随载具的 {@code getYRot()}，
     * 这样被玩家抱着、坐船坐矿车时朝向一致。但机械动力（Create）的载具实体不是这样工作的：
     * 它的 {@code getYRot()} 并不等于玩家看到的朝向（列车车厢的实际姿态由
     * {@code ContraptionRotationState} 决定，实体自身的 yRot 会随轨道曲率、车厢插值来回跳），
     * 强行每 tick 覆盖就会让女仆 360° 乱转。上游为此加了本标签
     * （issue #546，1.3.0 修 {@code carriage_contraption}，1.5.1 补 {@code seat}）。</p>
     *
     * <p>Create 的 {@code AbstractContraptionEntity#positionRider} 与
     * {@code SeatEntity#positionRider} 都<b>只摆位置、不碰朝向</b>（已 javap 核对 1.18.2 的
     * {@code create-fabric-0.5.1-c}），所以把这些载具排除后，女仆保持自身原有朝向 ——
     * 这正是上游两版的行为。</p>
     */
    public static final TagKey<EntityType<?>> MAID_VEHICLE_ROTATE_BLOCKLIST = TagKey.create(
            Registry.ENTITY_TYPE_REGISTRY,
            new ResourceLocation(TouhouLittleMaid.MOD_ID, "maid_vehicle_rotate_blocklist"));

    private InitTags() {
    }
}

