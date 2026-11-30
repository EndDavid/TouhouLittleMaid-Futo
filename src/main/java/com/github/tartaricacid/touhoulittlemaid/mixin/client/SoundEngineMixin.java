package com.github.tartaricacid.touhoulittlemaid.mixin.client;
import com.github.tartaricacid.touhoulittlemaid.client.sound.MaidSoundContext;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
/**
 * 记录「声音引擎正在装配哪一条声音」，供 {@link SoundBufferLibraryMixin} 取用。
 *
 * <h2>为什么不用 {@code @Redirect}</h2>
 * <p>本移植版最初在这里 redirect {@code SoundBufferLibrary#getStream}（因为 Forge 1.18.2 给
 * {@code SoundInstance} 打的 {@code getStream} 补丁在 Fabric 上不存在）。但同一段字节码里，
 * Etched 的 {@code SoundEngineMixin} 也 redirect 了同一个调用点：Mixin 对一条指令只允许一个
 * redirect，**落败的一方不会静默降级，而是直接让游戏崩掉**：</p>
 * <pre>
 * &#64;Redirect conflict. Skipping ... -&gt; redirected by ...
 * Critical injection failure: Redirector ... failed injection check, (0/1) succeeded.
 * </pre>
 * <p>实测两个方向都会崩：开发环境里本模组先应用（Etched 崩），整合包里 Etched 先应用（本模组崩，
 * 且报错被算到 ComputerCraft 的 entrypoint 头上，因为异常是在它触发类加载时抛出的）。</p>
 *
 * <h2>现在怎么做</h2>
 * <p>只保留两个 {@code @Inject}：{@code play} 入口记下实例、出口清掉。{@code @Inject} 之间不冲突，
 * 也不与任何 redirect 冲突，所以本模组与 Etched 可以共存。真正换流发生在
 * {@code SoundBufferLibrary#getStream} 的 HEAD（见 {@link SoundBufferLibraryMixin}）。</p>
 */
@Mixin(SoundEngine.class)
public class SoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"))
    private void touhouLittleMaid$beginPlay(SoundInstance instance, CallbackInfo ci) {
        MaidSoundContext.beginPlay(instance);
    }
    @Inject(method = "play", at = @At("RETURN"))
    private void touhouLittleMaid$endPlay(SoundInstance instance, CallbackInfo ci) {
        MaidSoundContext.endPlay();
    }
}
