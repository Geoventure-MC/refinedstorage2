package com.refinedmods.refinedstorage.neoforge.mixin;

import com.refinedmods.refinedstorage.common.legacy.LegacyItems;

import com.mojang.serialization.Dynamic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.fixes.ItemStackComponentizationFix;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Item tags became data components in 1.20.5. Convert ours along with those of the game.
 */
@Mixin(ItemStackComponentizationFix.class)
public abstract class AbstractItemStackComponentizationFixMixin {
    @Inject(method = "fixItemStack", at = @At("HEAD"))
    private static void refinedStorageFixItemStack(final ItemStackComponentizationFix.ItemStackData itemStack,
                                                   final Dynamic<?> dynamic,
                                                   final CallbackInfo ci) {
        final String id = itemStack.item;
        if (!id.startsWith("refinedstorage:")) {
            return;
        }
        final Tag converted = itemStack.tag.convert(NbtOps.INSTANCE).getValue();
        if (!(converted instanceof CompoundTag compoundTag)) {
            return;
        }
        final CompoundTag tag = compoundTag.copy();
        final CompoundTag components = LegacyItems.extractComponents(id, tag);
        components.forEach((type, value) -> itemStack.setComponent(
            type,
            new Dynamic<>(NbtOps.INSTANCE, value).convert(dynamic.getOps())
        ));
        itemStack.tag = new Dynamic<>(NbtOps.INSTANCE, (Tag) tag).convert(dynamic.getOps());
    }
}
