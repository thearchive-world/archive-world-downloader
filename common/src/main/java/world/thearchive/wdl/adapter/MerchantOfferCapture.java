// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.village.MerchantRecipeList;
import org.jspecify.annotations.Nullable;

final class MerchantOfferCapture {
    private MerchantOfferCapture() {}

    /**
     * Below 1.15 vanilla {@code ItemStack.write} puts each offer item's live {@code tag} compound into its output, so
     * the offers are detached before they are handed on. Without that, the drain-time scrub and map-id remap write into
     * the merchant's own stacks, and a re-stash on the next tick resolves the rewritten id as a fresh one.
     */
    static NBTTagCompound serialize(MerchantRecipeList offers) {
        NBTTagCompound holder = new NBTTagCompound();
        holder.put("Offers", offers.write().copy());
        return holder;
    }

    static void scrubAndRemapOffers(NBTTagCompound holder, boolean scrubCoordinates, @Nullable MapArchive archive) {
        NBTTagCompound offers = holder.get("Offers") instanceof NBTTagCompound ? (NBTTagCompound) holder.get("Offers")
                : null;
        NBTTagList recipes = offers != null && offers.get("Recipes") instanceof NBTTagList
                ? (NBTTagList) offers.get("Recipes")
                : null;
        if (offers == null || recipes == null) {
            return;
        }
        for (INBTBase element : recipes) {
            NBTTagCompound recipe = element instanceof NBTTagCompound ? (NBTTagCompound) element : null;
            NBTTagCompound sell = recipe != null && recipe.get("sell") instanceof NBTTagCompound
                    ? (NBTTagCompound) recipe.get("sell")
                    : null;
            if (recipe == null || sell == null) {
                continue;
            }
            if (scrubCoordinates) {
                ItemLocationScrub.scrubItem(sell);
            }
            if (archive != null) {
                archive.remapItem(sell);
            }
        }
    }
}
