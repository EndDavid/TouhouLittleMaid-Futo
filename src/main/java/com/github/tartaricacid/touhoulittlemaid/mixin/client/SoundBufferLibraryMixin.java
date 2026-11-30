package com.github.tartaricacid.touhoulittlemaid.mixin.client;
import com.github.tartaricacid.touhoulittlemaid.client.sound.MaidSoundContext;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.concurrent.CompletableFuture;
/**
 * 在「取流」这一步把女仆 AI 语音交给声音引擎。
 *
 * <p>选择这里而不是 {@code SoundEngine#play} 里的调用点，是因为 Etched 等模组也在那里 redirect
 * 同一条指令，两个 redirect 必然一方崩掉（详见 {@link SoundEngineMixin}）。本注入口与任何
 * redirect 都不冲突：Etched 的 redirect 在非「在线音频」的情况下正是回落到
 * {@code library.getStream(path, looping)}，于是照样会走到这里。</p>
 */
@Mixin(SoundBufferLibrary.class)
public class SoundBufferLibraryMixin {
    @Inject(method = "getStream", at = @At("HEAD"), cancellable = true)
    private void touhouLittleMaid$useAISoundStream(ResourceLocation path, boolean looping,
                                                   CallbackInfoReturnable<CompletableFuture<AudioStream>> cir) {
        CompletableFuture<AudioStream> stream = MaidSoundContext.overrideStream((SoundBufferLibrary) (Object) this, path, looping);
        if (stream != null) {
            cir.setReturnValue(stream);
        }
    }
}
