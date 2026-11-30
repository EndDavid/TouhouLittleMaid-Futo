package com.github.tartaricacid.touhoulittlemaid.client.sound;
import com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidAISoundInstance;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import java.util.concurrent.CompletableFuture;
/**
 * 「当前正在装配哪一条声音」的传递通道，把 {@code SoundEngine#play} 与
 * {@code SoundBufferLibrary#getStream} 串起来。
 *
 * <p>{@code play} 取流是一次同步调用，所以用 {@link ThreadLocal} 记录就够了；用 ThreadLocal 而不是
 * 普通字段，是为了不让某次异常遗留的状态被别的线程的取流请求拿走。</p>
 */
@Environment(EnvType.CLIENT)
public final class MaidSoundContext {
    private static final ThreadLocal<SoundInstance> PLAYING = new ThreadLocal<>();
    /** 回退到占位静音期间置位，避免 {@link #overrideStream} 递归接管自己发出的取流请求。 */
    private static final ThreadLocal<Boolean> FALLBACK = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private MaidSoundContext() {
    }
    public static void beginPlay(SoundInstance instance) {
        PLAYING.set(instance);
    }
    public static void endPlay() {
        PLAYING.remove();
        FALLBACK.remove();
    }
    /**
     * 当前装配的若是女仆 AI 语音，返回它的流；否则返回 {@code null} 表示「不接管，走原版」。
     *
     * @param library 取流对象本身（mixin 里的 {@code this}），解码失败时要用它拿注册的占位静音
     */
    public static CompletableFuture<AudioStream> overrideStream(SoundBufferLibrary library, ResourceLocation path, boolean looping) {
        if (Boolean.TRUE.equals(FALLBACK.get())) {
            return null;
        }
        if (!(PLAYING.get() instanceof MaidAISoundInstance maid)) {
            return null;
        }
        return maid.createStream().thenCompose(stream -> {
            if (stream != null) {
                return CompletableFuture.completedFuture(stream);
            }
            // 解码失败也要给一个流：直接回落 null 会让 SoundEngine 在 loadStream 里 NPE
            FALLBACK.set(Boolean.TRUE);
            try {
                return library.getStream(path, looping);
            } finally {
                FALLBACK.set(Boolean.FALSE);
            }
        });
    }
}
