package com.github.tartaricacid.touhoulittlemaid.client.resource.pojo;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * 女仆模型包中 {@code maid_model.json} 的描述对象。
 *
 * <p>JSON 字段名与上游完全一致，因此现有的模型包无需任何修改即可解析。
 * 上游该类还实现 {@code IModelInfo} 并携带聊天气泡等字段，那些属于背包/GUI 里程碑,
 * 这里先只保留渲染所需的部分。</p>
 */
public class MaidModelInfo implements IModelInfo {
    private static final float RENDER_ENTITY_SCALE_MIN = 0.2f;
    private static final float RENDER_ENTITY_SCALE_MAX = 2.0f;

    @SerializedName("name")
    private String name;

    @SerializedName("description")
    private List<String> description;

    @SerializedName("model")
    private ResourceLocation model;

    @SerializedName("texture")
    private ResourceLocation texture;

    @SerializedName("extra_textures")
    private List<ResourceLocation> extraTextures;

    @SerializedName("model_id")
    private ResourceLocation modelId;

    @SerializedName("use_sound_pack_id")
    private String useSoundPackId;

    @SerializedName("render_item_scale")
    private float renderItemScale = 1.0f;

    @SerializedName("render_entity_scale")
    private float renderEntityScale = 1.0f;

    @SerializedName("animation")
    private List<ResourceLocation> animation;

    @SerializedName("show_hata")
    private boolean showHata = true;

    @SerializedName("show_backpack")
    private boolean showBackpack = true;

    @SerializedName("show_custom_head")
    private boolean showCustomHead = true;

    @SerializedName("can_hold_trolley")
    private boolean canHoldTrolley = true;

    @SerializedName("can_hold_vehicle")
    private boolean canHoldVehicle = true;

    @SerializedName("can_riding_broom")
    private boolean canRidingBroom = true;

    @SerializedName("is_gecko")
    private boolean isGeckoModel = false;

    public ResourceLocation getTexture() {
        return texture;
    }

    public List<ResourceLocation> getExtraTextures() {
        return extraTextures;
    }

    public String getName() {
        return name;
    }

    public List<String> getDescription() {
        return description;
    }

    public List<ResourceLocation> getAnimation() {
        return animation;
    }

    /**
     * 覆盖动画文件列表。加载器会把本移植版执行不了的 {@code .js} 条目剔除后再写回
     * （本移植版没有 JS 动画引擎，见 GeckoModelLoader 的说明）。
     */
    public void setAnimation(List<ResourceLocation> animation) {
        this.animation = animation;
    }

    public ResourceLocation getModelId() {
        return modelId;
    }

    @Nullable
    public String getUseSoundPackId() {
        return useSoundPackId;
    }

    public ResourceLocation getModel() {
        return model;
    }

    public boolean isGeckoModel() {
        return isGeckoModel;
    }

    public float getRenderItemScale() {
        return renderItemScale;
    }

    public float getRenderEntityScale() {
        return renderEntityScale;
    }

    public boolean isShowHata() {
        return showHata;
    }

    public boolean isShowBackpack() {
        return showBackpack;
    }

    public boolean isShowCustomHead() {
        return showCustomHead;
    }

    public boolean isCanHoldTrolley() {
        return canHoldTrolley;
    }

    public boolean isCanHoldVehicle() {
        return canHoldVehicle;
    }

    public boolean isCanRidingBroom() {
        return canRidingBroom;
    }

    /**
     * 按基岩模型命名约定补全 {@code model} / {@code texture} 的默认位置。
     */
    public MaidModelInfo decorate() {
        if (description == null) {
            description = Collections.emptyList();
        }
        if (modelId == null) {
            throw new JsonSyntaxException("Expected \"model_id\" in model");
        }
        if (model == null) {
            model = new ResourceLocation(modelId.getNamespace(), "models/entity/" + modelId.getPath() + ".json");
        }
        if (texture == null) {
            texture = new ResourceLocation(modelId.getNamespace(), "textures/entity/" + modelId.getPath() + ".png");
        }
        if (name == null) {
            name = String.format("{model.%s.%s.name}", modelId.getNamespace(), modelId.getPath());
        }
        applyDefaultInnerAnimations();
        renderEntityScale = Mth.clamp(renderEntityScale, RENDER_ENTITY_SCALE_MIN, RENDER_ENTITY_SCALE_MAX);
        return this;
    }

    /**
     * 没有声明 {@code animation} 的模型，补上默认动画。
     *
     * <p>上游 {@code MaidModelInfo#decorate} 在 {@code animation} 为空时补一份 <b>15 条</b>的
     * 默认动画表（{@code anewarray 15}，索引 0..14）。本移植版只补其中 2 条，其余 13 条
     * 已有等价实现，再叠一遍会打架 —— {@code sit/default} 会按 {@code sittingPosture}
     * 直接写腿骨，而旧版模型的坐姿是由 {@code maid_legacy.animation.json} 的 {@code sit}
     * 关键帧给的；{@code arm/default}、{@code arm/swing} 同理，已由 {@code armed_pose} /
     * {@code use_mainhand} / {@code use_offhand} 三支 JSON 姿态替代；{@code head/blink}、
     * {@code armor/default}、{@code wing/default} 则在 {@code MaidRenderer} /
     * {@code GeckoMaidEntity} 里逐帧写过。</p>
     *
     * <p>留下的是<b>没有任何替代实现</b>的两条：</p>
     * <ul>
     *     <li>{@code sit/skirt_rotation.js} —— 缺了它，坐下时裙子还是站着的形状。
     *         与模型自带的 {@code skirt} 骨骼无关，只看有没有专用骨骼
     *         {@code sittingRotationSkirt}（坐下时绕 X 轴抬 -0.567 rad，约 32.5 度）。</li>
     *     <li>{@code base/float/default.js} —— 让 {@code sinFloat} / {@code cosFloat} /
     *         {@code _sinFloat} / {@code _cosFloat} 四根骨骼上下浮动，也就是「身边的悬浮物」
     *         （骚灵三姐妹的乐器、帕秋莉的书、妖梦的半灵……）。上游把它排在默认表最后一条，
     *         所以只有自带 {@code animation} 的模型才会显式写它 —— 144 个内置模型里仅 3 个
     *         这么做，另外 23 个含这几根骨骼的模型全靠这张默认表。缺了它，这 26 个角色的
     *         悬浮物会完全静止。</li>
     * </ul>
     */
    private void applyDefaultInnerAnimations() {
        if (!this.isGeckoModel && (this.animation == null || this.animation.isEmpty())) {
            // 顺序与上游默认表一致：skirt_rotation 是第 14 条，float/default 是第 15 条
            this.animation = List.of(
                    new ResourceLocation(TouhouLittleMaid.MOD_ID, "animation/maid/default/sit/skirt_rotation.js"),
                    new ResourceLocation(TouhouLittleMaid.MOD_ID, "animation/base/float/default.js"));
        }
    }
}