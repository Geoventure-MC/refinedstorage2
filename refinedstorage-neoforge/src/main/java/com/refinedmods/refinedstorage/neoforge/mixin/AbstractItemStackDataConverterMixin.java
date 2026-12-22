package com.refinedmods.refinedstorage.neoforge.mixin;

import com.refinedmods.refinedstorage.common.legacy.LegacyItems;

import net.minecraft.nbt.CompoundTag;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Servers that are based on Paper do not use the data fixers of the game for chunks, entities and players.
 */
@Pseudo
@Mixin(
    targets = "ca.spottedleaf.dataconverter.minecraft.converters.itemstack.ConverterItemStackToDataComponents",
    remap = false
)
public abstract class AbstractItemStackDataConverterMixin {
    @Inject(method = "convertItem", at = @At("RETURN"))
    private static void refinedStorageConvertItem(final CallbackInfoReturnable<Object> ci) {
        final Object item = ci.getReturnValue();
        if (item == null) {
            return;
        }
        try {
            if (item.getClass().getMethod("getTag").invoke(item) instanceof CompoundTag tag) {
                LegacyItems.convertCustomData(tag);
            }
        } catch (final ReflectiveOperationException e) {
            LoggerFactory.getLogger(LegacyItems.class).warn("Could not convert legacy item {}", item, e);
        }
    }
}
