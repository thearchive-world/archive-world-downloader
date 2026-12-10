// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.storage.MapData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.MapSinkImpl;
import world.thearchive.wdl.testsupport.TestRegistries;

class MapSinkRoundTripTest {
    private final MapSink sink = new MapSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static MapData clientMap(byte scale) {
        MapData map = new MapData("map");
        map.scale = scale;
        map.dimension = DimensionType.OVERWORLD;
        map.colors[0] = (byte) 42;
        map.colors[100] = (byte) -7;
        map.colors[16383] = (byte) 99;
        return map;
    }

    private MapData roundTrip(MapData map) {
        INBTBase data = sink.serializeMap(map);
        MapData back = new MapData("map");
        back.read((NBTTagCompound) data);
        return back;
    }

    @Test
    void serializeMapPreservesTheImageDimensionAndScale() {
        MapData map = clientMap((byte) 2);

        NBTTagCompound data = (NBTTagCompound) sink.serializeMap(map);
        MapData back = new MapData("map");
        back.read(data);

        assertArrayEquals(map.colors, back.colors, "the 128x128 image survives the serialize");
        assertEquals(map.dimension, back.dimension, "the dimension survives");
        assertEquals(map.scale, back.scale, "the scale survives");
        assertFalse(data.contains("locked"),
                "map locking is a 1.14 addition, so no locked key is written at this band");
    }

    @Test
    void aMapSerializeWritesNoLockedKeyWithItsImage() {
        MapData map = clientMap((byte) 0);

        NBTTagCompound data = (NBTTagCompound) sink.serializeMap(map);
        MapData back = new MapData("map");
        back.read(data);

        assertFalse(data.contains("locked"),
                "no map locking at this band, so the serialize writes no locked key the newer-band auto-lock would");
        assertEquals((byte) 42, back.colors[0], "the map's image survives the serialize");
    }

    @Test
    void aDimensionlessMapStillSerializesItsImage() {
        // A filled map can reach the client with a null dimension, which vanilla save dereferences.
        MapData map = clientMap((byte) 1);
        map.dimension = null;

        MapData back = roundTrip(map);

        assertArrayEquals(map.colors, back.colors, "the image survives a dimensionless serialize");
        assertEquals(DimensionType.OVERWORLD, back.dimension, "the serialize stands in the overworld key");
        assertNull(map.dimension, "the live client map is left with its null dimension");
    }

    @Test
    void theSerializedTagDoesNotAliasTheLiveColors() {
        MapData map = clientMap((byte) 0);

        NBTTagCompound data = (NBTTagCompound) sink.serializeMap(map);
        data.getByteArray("colors")[0] = (byte) 7;

        assertEquals((byte) 42, map.colors[0],
                "the live client map keeps its image when the tag handed to the writer thread is written to");
    }

    @Test
    void theDimensionlessSerializeDoesNotAliasTheLiveColorsEither() {
        // The null-dimension stand-in is a second serialize return, which a fixture carrying a dimension never reaches.
        MapData map = clientMap((byte) 0);
        map.dimension = null;

        NBTTagCompound data = (NBTTagCompound) sink.serializeMap(map);
        data.getByteArray("colors")[0] = (byte) 7;

        assertEquals((byte) 42, map.colors[0],
                "the proxy-relayed map keeps its image when the tag handed to the writer thread is written to");
    }
}
