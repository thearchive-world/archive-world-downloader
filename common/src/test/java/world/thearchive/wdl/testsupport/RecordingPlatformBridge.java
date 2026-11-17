// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.ToastCopy;

public final class RecordingPlatformBridge extends HeadlessPlatformBridge {
    private final List<ChatCopy> sent = new ArrayList<>();

    public RecordingPlatformBridge(Path configDirectory) {
        super(configDirectory);
    }

    @Override
    public void sendChat(ChatCopy line) {
        sent.add(line);
    }

    @Override
    public void sendToast(ToastCopy toast) {}

    public List<ChatCopy> sent() {
        return sent;
    }

    public List<String> sentKeys() {
        List<String> keys = new ArrayList<>();
        for (ChatCopy line : sent) {
            keys.add(line.translationKey());
        }
        return keys;
    }
}
