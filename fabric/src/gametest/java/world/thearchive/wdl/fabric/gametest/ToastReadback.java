// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

final class ToastReadback {
    private ToastReadback() {}

    static @Nullable String latestText(Minecraft minecraft) {
        SystemToast toast = newestSystemToast(minecraft.getToastManager());
        if (toast == null) {
            return null;
        }
        StringBuilder text = new StringBuilder(titleOf(toast));
        for (String line : bodyLinesOf(toast)) {
            text.append(' ').append(line);
        }
        return text.toString();
    }

    /**
     * Empty the queued and visible toast lists, so a following refusal is neither deduplicated nor mistaken for a prior
     * one.
     */
    static void clear(Minecraft minecraft) {
        ToastManager manager = minecraft.getToastManager();
        queued(manager).clear();
        visibleInstances(manager).clear();
    }

    private static @Nullable SystemToast newestSystemToast(ToastManager manager) {
        SystemToast newest = null;
        for (Object visible : visibleInstances(manager)) {
            Toast toast = toastOfInstance(visible);
            if (toast instanceof SystemToast systemToast) {
                newest = systemToast;
            }
        }
        // The queue holds the freshly added, not-yet-promoted toasts; the last one added is the newest.
        for (Object queued : queued(manager)) {
            if (queued instanceof SystemToast systemToast) {
                newest = systemToast;
            }
        }
        return newest;
    }

    private static String titleOf(SystemToast toast) {
        Object title = readField(toast, SystemToast.class, "title");
        return title instanceof Component component ? component.getString() : "";
    }

    private static List<String> bodyLinesOf(SystemToast toast) {
        List<String> rendered = new ArrayList<>();
        Object lines = readField(toast, SystemToast.class, "messageLines");
        if (!(lines instanceof Collection<?> collection)) {
            return rendered;
        }
        for (Object line : collection) {
            if (line instanceof FormattedCharSequence sequence) {
                StringBuilder builder = new StringBuilder();
                sequence.accept((index, style, codePoint) -> {
                    builder.appendCodePoint(codePoint);
                    return true;
                });
                rendered.add(builder.toString());
            }
        }
        return rendered;
    }

    @SuppressWarnings("unchecked")
    private static Collection<Object> queued(ToastManager manager) {
        Object value = readField(manager, ToastManager.class, "queued");
        return value instanceof Collection ? (Collection<Object>) value : new ArrayDeque<>();
    }

    @SuppressWarnings("unchecked")
    private static Collection<Object> visibleInstances(ToastManager manager) {
        Object value = readField(manager, ToastManager.class, "visibleToasts");
        return value instanceof Collection ? (Collection<Object>) value : new ArrayList<>();
    }

    private static Toast toastOfInstance(Object instance) {
        try {
            Method getToast = instance.getClass().getMethod("getToast");
            getToast.setAccessible(true);
            return (Toast) getToast.invoke(instance);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("toast instance did not expose getToast()", e);
        }
    }

    private static @Nullable Object readField(Object target, Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("could not read " + owner.getSimpleName() + "." + name, e);
        }
    }
}
