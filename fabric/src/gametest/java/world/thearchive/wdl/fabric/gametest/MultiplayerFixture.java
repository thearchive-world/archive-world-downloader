// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestClientWorldContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * It stands up an in-process dedicated server and connects the client to it over a real connection, so
 * {@code Minecraft.isLocalServer()} is false and the production {@code !isLocalServer()} activation gate holds, the
 * path the mod actually runs.
 */
@SuppressWarnings("UnstableApiUsage")
final class MultiplayerFixture implements AutoCloseable {
    private final TestDedicatedServerContext server;
    private final TestServerConnection connection;

    private MultiplayerFixture(TestDedicatedServerContext server, TestServerConnection connection) {
        this.server = server;
        this.connection = connection;
    }

    static MultiplayerFixture connect(ClientGameTestContext context) {
        Properties properties = new Properties();
        properties.setProperty("white-list", "false");
        TestDedicatedServerContext server = context.worldBuilder().createServer(properties);
        TestServerConnection connection = server.connect();
        connection.getClientWorld().waitForChunksDownload();
        context.waitFor(client -> client.player != null && client.level != null);
        server.runCommand("gamemode creative @a");
        return new MultiplayerFixture(server, connection);
    }

    static MultiplayerFixture connectWithEntityRange(ClientGameTestContext context, int broadcastPercentage) {
        Properties properties = new Properties();
        properties.setProperty("entity-broadcast-range-percentage", Integer.toString(broadcastPercentage));
        properties.setProperty("white-list", "false");
        TestDedicatedServerContext server = context.worldBuilder().createServer(properties);
        TestServerConnection connection = server.connect();
        connection.getClientWorld().waitForChunksDownload();
        context.waitFor(client -> client.player != null && client.level != null);
        server.runCommand("gamemode creative @a");
        return new MultiplayerFixture(server, connection);
    }

    TestServerContext server() {
        return server;
    }

    TestClientWorldContext clientWorld() {
        return connection.getClientWorld();
    }

    void closeAfterKick(ClientGameTestContext context) {
        context.waitFor(client -> client.level == null);
        server.close();
        context.waitTicks(2);
        context.setScreen(TitleScreen::new);
    }

    @Override
    public void close() {
        connection.close();
        server.close();
    }
}
