// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

/**
 * The data ids of the synced keys {@link DespawningMobs} reads, none of them public in the game. Each id names its key
 * only on an entity of the class that declares the key.
 */
public final class MobDataIds {
    public final int customName;
    public final int carriedBlock;
    public final int guardianStatus;
    public final int skeletonVariant;

    public MobDataIds(int customName, int carriedBlock, int guardianStatus, int skeletonVariant) {
        this.customName = customName;
        this.carriedBlock = carriedBlock;
        this.guardianStatus = guardianStatus;
        this.skeletonVariant = skeletonVariant;
    }
}
