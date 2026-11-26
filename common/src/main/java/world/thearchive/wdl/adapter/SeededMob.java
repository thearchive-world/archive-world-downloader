// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;

/** A mob of a listed kind that the start read found in view, by its entity id and UUID. */
public record SeededMob(int id, UUID uuid) {}
