package dev.deepdarkhud.mixin;

import dev.deepdarkhud.DeepDarkHud;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/* Подстраивает громкость звуков Вардена (entity.warden.*) по настройке мода. */
@Mixin(AbstractSoundInstance.class)
public abstract class AbstractSoundInstanceMixin {
    @Inject(method = "getVolume", at = @At("RETURN"), cancellable = true, require = 0)
    private void deepdarkhud$wardenVolume(CallbackInfoReturnable<Float> cir) {
        float k = DeepDarkHud.wardenVolume();
        if (k == 1.0F) return;
        Identifier id = ((SoundInstance) (Object) this).getIdentifier();
        if (id != null && id.getPath().startsWith("entity.warden.")) {
            cir.setReturnValue(cir.getReturnValue() * k);
        }
    }
}
