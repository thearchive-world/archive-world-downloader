// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.dimension.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.MapManifest;
import world.thearchive.wdl.testsupport.TestRegistries;

class MerchantOfferCaptureTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    /**
     * A compass carrying the raw {@code LodestonePos}/{@code LodestoneDimension} keys {@link ItemLocationScrub} scrubs.
     * The scrub keeps those keys in its target set across bands even where the lodestone item itself does not exist
     * yet, so the transform is exercised by writing the keys onto a plain item's {@code tag} directly.
     */
    private static ItemStack lodestoneCompass() {
        ItemStack compass = new ItemStack(Items.COMPASS);
        BlockPos pos = new BlockPos(128, 64, -512);
        NBTTagCompound tag = compass.getOrCreateTag();
        tag.put("LodestonePos", NBTUtil.writeBlockPos(pos));
        tag.putString("LodestoneDimension", DimensionType.getKey(DimensionType.OVERWORLD).toString());
        tag.putBoolean("LodestoneTracked", true);
        return compass;
    }

    private static ItemStack filledMap(int mapId) {
        ItemStack map = new ItemStack(Items.FILLED_MAP);
        map.getOrCreateTag().putInt("map", mapId);
        return map;
    }

    private static MerchantRecipeList offering(ItemStack sell) {
        MerchantRecipeList offers = new MerchantRecipeList();
        offers.add(new MerchantRecipe(new ItemStack(Items.EMERALD, 1), sell));
        return offers;
    }

    private static NBTTagCompound holderSelling(ItemStack sell) {
        return MerchantOfferCapture.serialize(offering(sell));
    }

    private static NBTTagCompound sellItemTag(NBTTagCompound holder) {
        return holder.getCompound("Offers").getList("Recipes", 10).getCompound(0)
                .getCompound("sell").getCompound("tag");
    }

    private static boolean sellHasLodestoneTarget(NBTTagCompound holder) {
        return sellItemTag(holder).contains("LodestonePos");
    }

    @Test
    void serializeRoundTripsOffersUnderRecipes() {
        NBTTagCompound holder = MerchantOfferCapture.serialize(offering(new ItemStack(Items.DIAMOND)));

        assertEquals(1, holder.getCompound("Offers").getList("Recipes", 10).size(), "one offer under Recipes");
        assertFalse(holder.contains("Xp"),
                "no trade-experience key: trade experience is a 1.14 addition, absent at this band");
    }

    @Test
    void serializeWritesNoTradeExperienceKey() {
        NBTTagCompound holder = MerchantOfferCapture.serialize(new MerchantRecipeList());

        assertFalse(holder.contains("Xp"), "the capture writes no trade-experience key at this band");
    }

    @Test
    void scrubBlanksLodestoneTargetOnSellItem() {
        NBTTagCompound holder = holderSelling(lodestoneCompass());
        assertTrue(sellHasLodestoneTarget(holder), "precondition: the sell compass carries a target");

        MerchantOfferCapture.scrubAndRemapOffers(holder, true, null);

        assertFalse(sellHasLodestoneTarget(holder), "the sell item's lodestone target is blanked");
    }

    @Test
    void scrubLeavesTargetWhenCoordinatesKept() {
        NBTTagCompound holder = holderSelling(lodestoneCompass());

        MerchantOfferCapture.scrubAndRemapOffers(holder, false, null);

        assertTrue(sellHasLodestoneTarget(holder), "the opt-in keeps the sell item's target");
    }

    @Test
    void remapsSellFilledMapIdThroughArchive() {
        NBTTagCompound holder = holderSelling(filledMap(7));
        MapArchive archive = new MapArchive(MapManifest.empty(), sessionId -> null, (archiveId, dataTag) -> {});

        MerchantOfferCapture.scrubAndRemapOffers(holder, false, archive);

        assertNotEquals(7, sellItemTag(holder).getInt("map"), "the session map id was rewritten to an archive id");
    }

    @Test
    void remappingTheCapturedOffersLeavesTheLiveSellStackAlone() {
        ItemStack live = filledMap(7);
        NBTTagCompound holder = holderSelling(live);
        MapArchive archive = new MapArchive(MapManifest.empty(), sessionId -> null, (archiveId, dataTag) -> {});

        MerchantOfferCapture.scrubAndRemapOffers(holder, false, archive);

        assertNotEquals(7, sellItemTag(holder).getInt("map"), "the captured holder carries the archive id");
        assertEquals(7, live.getOrCreateTag().getInt("map"),
                "the live offer keeps the server's map id, so the trade still sells the map it advertises");
    }

    @Test
    void reStashingTheSameLiveOffersResolvesToOneArchiveId() {
        ItemStack live = filledMap(7);
        MapArchive archive = new MapArchive(MapManifest.empty(), sessionId -> null, (archiveId, dataTag) -> {});

        NBTTagCompound first = holderSelling(live);
        MerchantOfferCapture.scrubAndRemapOffers(first, false, archive);
        // Read before the second pass: a holder that still aliases the live stack would report the later id here.
        int firstId = sellItemTag(first).getInt("map");
        NBTTagCompound second = holderSelling(live);
        MerchantOfferCapture.scrubAndRemapOffers(second, false, archive);

        assertEquals(firstId, sellItemTag(second).getInt("map"),
                "a holder re-stashed on a later tick resolves to the same archive id rather than a fresh one");
    }

    @Test
    void scrubIgnoresHolderWithNoOffers() {
        NBTTagCompound holder = new NBTTagCompound();

        MerchantOfferCapture.scrubAndRemapOffers(holder, true, null);

        assertTrue(holder.isEmpty(), "a holder with no Offers is left untouched, no throw");
    }

    @Test
    void scrubSkipsRecipeWithNoSell() {
        NBTTagCompound holder = holderSelling(new ItemStack(Items.DIAMOND));
        holder.getCompound("Offers").getList("Recipes", 10).getCompound(0).remove("sell");

        MerchantOfferCapture.scrubAndRemapOffers(holder, true, null);
    }
}
