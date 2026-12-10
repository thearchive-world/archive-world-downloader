// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Maps;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiListExtended;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.GuiYesNo;
import net.minecraft.client.gui.IGuiEventListener;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.RenderSurface;
import world.thearchive.wdl.adapter.impl.RenderSurfaceImpl;
import world.thearchive.wdl.core.BrandColors;
import world.thearchive.wdl.core.CaptureToggleGuard;
import world.thearchive.wdl.core.ConfigOption;
import world.thearchive.wdl.core.ConfigSchema;
import world.thearchive.wdl.core.CuratedGameRule;
import world.thearchive.wdl.core.HudAnchor;
import world.thearchive.wdl.core.HudPeekMode;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.RecaptureMode;
import world.thearchive.wdl.core.SettingsDraft;
import world.thearchive.wdl.core.SettingsLayout;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.WorldType;

public final class WdlSettingsScreen extends GuiScreen {
    private static final int TAB_TOP = 6;
    private static final int TAB_HEIGHT = 20;
    private static final int ROW_BAND_MAX = 345;
    private static final int LIST_TOP = TAB_TOP + TAB_HEIGHT + 6;
    private static final int FOOTER_HEIGHT = 32;
    private static final int ROW_HEIGHT = 24;
    private static final int CONTROL_WIDTH = 100;
    private static final int CONTROL_HEIGHT = 20;
    private static final int REVERT_WIDTH = 20;
    private static final int GAP = 4;
    private static final String CAPTURE_WARNING_GLYPH = "⚠";
    private static final String REVERT_ICON = "revert";
    private static final int REVERT_ICON_WIDTH = 10;
    private static final int REVERT_ICON_HEIGHT = 10;

    private static final Set<String> HIDDEN_ROWS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("lockDownloadedMaps", "saveItemCoordinates")));

    private final @Nullable GuiScreen parent;
    private final SettingsDraft draft;
    private final Consumer<WdlConfig> onSave;
    private final Map<String, CuratedGameRule> curatedById;
    private final Predicate<String> modLoaded;

    private int activeTab;
    private @Nullable GuiButton defaults;
    private @Nullable SettingsList list;
    private final List<Map.Entry<IGuiEventListener, ITextComponent>> hoverTooltips = new ArrayList<>();

    public WdlSettingsScreen(@Nullable GuiScreen parent, WdlConfig live, Consumer<WdlConfig> onSave,
            List<CuratedGameRule> curatedGameRules, Predicate<String> modLoaded) {
        this.parent = parent;
        this.draft = SettingsDraft.of(live);
        this.onSave = onSave;
        this.curatedById = index(curatedGameRules);
        this.modLoaded = modLoaded;
    }

    private static Map<String, CuratedGameRule> index(List<CuratedGameRule> rules) {
        Map<String, CuratedGameRule> byId = new HashMap<>();
        for (CuratedGameRule rule : rules) {
            byId.put(rule.id(), rule);
        }
        return byId;
    }

    private void rebuildWidgets() {
        this.buttons.clear();
        this.children.clear();
        initGui();
    }

    @Override
    protected void initGui() {
        this.hoverTooltips.clear();
        SettingsList settingsList = new SettingsList(Minecraft.getInstance(), this.width, this.height,
                LIST_TOP, this.height - FOOTER_HEIGHT, ROW_HEIGHT);
        populate(settingsList);
        this.list = settingsList;
        this.children.add(settingsList);

        buildTabStrip();
        buildFooter();
    }

    private void buildTabStrip() {
        int count = SettingsLayout.TABS.size();
        ColumnBounds column = optionColumn();
        int tabWidth = column.width() / count;
        for (int i = 0; i < count; i++) {
            int index = i;
            int tabX = column.left() + i * tabWidth;
            int thisTabWidth = i == count - 1 ? column.right() - tabX : tabWidth;
            ITextComponent title = new TextComponentTranslation(
                    SettingsLayout.tabLabelKey(SettingsLayout.TABS.get(i).id()));
            GuiButton tab = new GuiButton(0, tabX, TAB_TOP, thisTabWidth, TAB_HEIGHT, title.getString()) {
                @Override
                public void onClick(double mouseX, double mouseY) {
                    selectTab(index);
                }
            };
            tab.enabled = i != this.activeTab; // the active tab reads as pressed by being inert
            addButton(tab);
        }
    }

    private int contentBandWidth() {
        return Math.min(this.width - 20, ROW_BAND_MAX);
    }

    /**
     * The visible option column the tab strip and footer both bracket: labels start at the row content inset. Matching
     * the list's own width/2 - band/2 origin keeps them aligned.
     */
    private ColumnBounds optionColumn() {
        int band = contentBandWidth();
        int left = this.width / 2 - band / 2 + 2;
        int right = left + (band - 4) - REVERT_WIDTH - GAP;
        return new ColumnBounds(left, right);
    }

    private static final class ColumnBounds {
        private final int left;
        private final int right;

        ColumnBounds(int left, int right) {
            this.left = left;
            this.right = right;
        }

        int left() {
            return left;
        }

        int right() {
            return right;
        }

        int width() {
            return this.right - this.left;
        }
    }

    private void buildFooter() {
        ColumnBounds column = optionColumn();
        int buttonWidth = (column.width() - 2 * GAP) / 3;
        int footerY = this.height - 26;
        int doneX = column.left();
        int defaultsX = doneX + buttonWidth + GAP;
        int discardX = defaultsX + buttonWidth + GAP;
        addButton(new GuiButton(0, doneX, footerY, buttonWidth, 20, I18n.format("gui.done")) {
            @Override
            public void onClick(double mouseX, double mouseY) {
                close();
            }
        });
        this.defaults = addButton(new GuiButton(0, defaultsX, footerY, buttonWidth, 20,
                I18n.format("wdl.settings.defaults")) {
            @Override
            public void onClick(double mouseX, double mouseY) {
                onDefaults();
            }
        });
        addButton(new GuiButton(0, discardX, footerY, column.right() - discardX, 20,
                I18n.format("wdl.settings.discard")) {
            @Override
            public void onClick(double mouseX, double mouseY) {
                onDiscard();
            }
        });
    }

    @Override
    public void render(int mouseX, int mouseY, float partialTick) {
        this.drawDefaultBackground();
        // The Defaults button grays out (never hides, keeping the footer stable and the feature discoverable).
        if (this.defaults != null) {
            boolean atDefaults = this.draft.isAtDefaults(this::isRowVisible);
            if (this.defaults.enabled == atDefaults) {
                this.defaults.enabled = !atDefaults;
            }
        }
        // GuiScreen.render paints only its buttons and labels, so the list is drawn by hand. It draws before the
        // buttons: this list fills tiled dirt above and below itself, which is what hides its unclipped row overflow at
        // the top and bottom edges (it does not scissor), so drawing it first lets that fill hide the overflow while
        // the tab strip and footer buttons paint on top of it. Drawing it after would bury both.
        if (this.list != null) {
            this.list.drawScreen(mouseX, mouseY, partialTick);
        }
        super.render(mouseX, mouseY, partialTick);
        for (Map.Entry<IGuiEventListener, ITextComponent> tip : this.hoverTooltips) {
            if (isControlHovered(tip.getKey(), mouseX, mouseY)) {
                this.drawHoveringText(this.fontRenderer.listFormattedStringToWidth(tip.getValue().getString(), 200),
                        mouseX, mouseY);
                break;
            }
        }
    }

    private static void setControlActive(IGuiEventListener control, boolean active) {
        if (control instanceof GuiButton) {
            ((GuiButton) control).enabled = active;
        } else {
            ((GuiTextField) control).setEnabled(active);
        }
    }

    private static void setControlPosition(IGuiEventListener control, int x, int y) {
        if (control instanceof GuiButton) {
            GuiButton button = (GuiButton) control;
            button.x = x;
            button.y = y;
        } else {
            GuiTextField box = (GuiTextField) control;
            box.x = x;
            box.y = y;
        }
    }

    private static int controlWidth(IGuiEventListener control) {
        return control instanceof GuiButton ? ((GuiButton) control).getWidth() : CONTROL_WIDTH;
    }

    private static void renderControl(IGuiEventListener control, int mouseX, int mouseY, float partialTick) {
        if (control instanceof GuiButton) {
            ((GuiButton) control).render(mouseX, mouseY, partialTick);
        } else {
            ((GuiTextField) control).drawTextField(mouseX, mouseY, partialTick);
        }
    }

    private static boolean isControlHovered(IGuiEventListener control, int mouseX, int mouseY) {
        if (control instanceof GuiButton) {
            return ((GuiButton) control).isMouseOver();
        }
        GuiTextField box = (GuiTextField) control;
        return mouseX >= box.x && mouseX < box.x + CONTROL_WIDTH
                && mouseY >= box.y && mouseY < box.y + CONTROL_HEIGHT;
    }

    private void selectTab(int index) {
        this.activeTab = index;
        rebuildWidgets();
    }

    private void populate(SettingsList settingsList) {
        SettingsLayout.Tab tab = SettingsLayout.TABS.get(this.activeTab);
        for (SettingsLayout.Section section : tab.sections()) {
            List<String> visibleKeys = new ArrayList<>();
            for (String key : section.optionKeys()) {
                if (isRowVisible(key)) {
                    visibleKeys.add(key);
                }
            }
            boolean hasGameRuleRows = section.isGameRuleGroup() && !this.curatedById.isEmpty();
            if (visibleKeys.isEmpty() && !hasGameRuleRows) {
                continue;
            }
            if (section.labelKey() != null) {
                settingsList.add(new HeaderRow(section.labelKey()));
            }
            for (String key : visibleKeys) {
                Control control = buildControl(key);
                applyTooltip(control.widget(), key);
                settingsList.add(new OptionRow(key, control.widget(), control.refresh(),
                        SettingsLayout.masterKey(key)));
            }
            if (section.isGameRuleGroup()) {
                for (String id : SettingsLayout.GAME_RULE_ORDER) {
                    CuratedGameRule rule = this.curatedById.get(id);
                    if (rule != null) {
                        settingsList.add(new GameRuleRow(rule));
                    }
                }
            }
        }
    }

    private boolean isRowVisible(String key) {
        if (HIDDEN_ROWS.contains(key)) {
            return false;
        }
        Set<String> required = SettingsLayout.requiredMods(key);
        if (!required.isEmpty() && required.stream().noneMatch(this.modLoaded)) {
            return false;
        }
        return true;
    }

    private Control buildControl(String key) {
        ConfigOption option = ConfigSchema.option(key);
        switch (option.type()) {
            case BOOLEAN:
                WdlCycleButton<Boolean> toggle = new WdlCycleButton<>(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT,
                        ImmutableList.of(Boolean.TRUE, Boolean.FALSE), this.draft.getBoolean(key),
                        value -> value ? new TextComponentTranslation("options.on")
                                : new TextComponentTranslation("options.off"),
                        (button, value) -> onBoolChange(key, value));
                return new Control(toggle, () -> toggle.setValue(this.draft.getBoolean(key)));
            case INTEGER:
                IntSlider intSlider = new IntSlider(key, (int) option.min(), (int) option.max());
                return new Control(intSlider, intSlider::syncFromDraft);
            case FLOAT:
                FloatSlider floatSlider = new FloatSlider(key, (float) option.min(), (float) option.max());
                return new Control(floatSlider, floatSlider::syncFromDraft);
            case ENUM:
                return enumControl(key);
            case LONG:
                return textControl(key);
            default:
                throw new IllegalStateException("no settings widget for " + option.type() + " (" + key + ")");
        }
    }

    private Control enumControl(String key) {
        switch (key) {
            case "hudAnchor":
                return cycleControl(key, HudAnchor.class, ImmutableList.copyOf(HudAnchor.values()),
                        this.draft.getEnum(key, HudAnchor.class));
            case "hudPeekMode":
                return cycleControl(key, HudPeekMode.class, ImmutableList.copyOf(HudPeekMode.values()),
                        this.draft.getEnum(key, HudPeekMode.class));
            case "worldType":
                return cycleControl(key, WorldType.class, ImmutableList.copyOf(WorldType.values()),
                        this.draft.getEnum(key, WorldType.class));
            case "recaptureChunks":
                return recaptureControl(key);
            case "unscannedColor":
                return markerControl(key, MarkerHue.RED);
            case "recoveredColor":
                return markerControl(key, MarkerHue.VIOLET);
            case "skippedColor":
                return markerControl(key, MarkerHue.YELLOW);
            case "overlayCoveredColor":
                return markerControl(key, MarkerHue.TEAL);
            case "overlaySuspectColor":
                return markerControl(key, MarkerHue.AMBER);
            default:
                throw new IllegalStateException("unmapped enum option " + key);
        }
    }

    private Control markerControl(String key, MarkerHue brandDefault) {
        MarkerHue current = this.draft.getEnum(key, MarkerHue.class);
        List<MarkerHue> values = new ArrayList<>(MarkerHue.presetCycle(brandDefault));
        if (!values.contains(current)) {
            values.add(0, current); // a hand-set out-of-cycle hue shows as the current step, then cycles into preset
        }
        return cycleControl(key, MarkerHue.class, values, current);
    }

    private <E extends Enum<E>> Control cycleControl(String key, Class<E> type, List<E> values, E initial) {
        WdlCycleButton<E> cycle = new WdlCycleButton<>(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, values, initial,
                value -> new TextComponentTranslation(valueLabelKey(value)),
                (button, value) -> this.draft.set(key, value.name()));
        return new Control(cycle, () -> cycle.setValue(this.draft.getEnum(key, type)));
    }

    private Control recaptureControl(String key) {
        WdlCycleButton<RecaptureMode> cycle = new WdlCycleButton<>(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT,
                ImmutableList.copyOf(RecaptureMode.values()), this.draft.getEnum(key, RecaptureMode.class),
                value -> new TextComponentTranslation(valueLabelKey(value)),
                (button, value) -> onRecaptureChange(key, value));
        return new Control(cycle, () -> cycle.setValue(this.draft.getEnum(key, RecaptureMode.class)));
    }

    private void onRecaptureChange(String key, RecaptureMode value) {
        RecaptureMode current = this.draft.getEnum(key, RecaptureMode.class);
        if (CaptureToggleGuard.whenReducingRecapture(current, value) != CaptureToggleGuard.NONE) {
            showReduceRecaptureConfirm(key, value);
        } else {
            this.draft.set(key, value.name());
        }
    }

    private void showReduceRecaptureConfirm(String key, RecaptureMode value) {
        Minecraft minecraft = Minecraft.getInstance();
        BooleanConsumer choice = confirmed -> {
            if (confirmed) {
                this.draft.set(key, value.name());
            }
            minecraft.displayGuiScreen(this);
        };
        String messageKey = value == RecaptureMode.OFF
                ? "wdl.settings.confirm.recapture.to_off.message"
                : "wdl.settings.confirm.recapture.to_nearby.message";
        minecraft.displayGuiScreen(new WdlCaptureDisableConfirmScreen(choice,
                new TextComponentTranslation("wdl.settings.confirm.recapture.title",
                        amberComponent(new TextComponentTranslation(valueLabelKey(value)))),
                new TextComponentTranslation(messageKey),
                new TextComponentTranslation("wdl.settings.confirm.recapture.confirm"),
                new TextComponentTranslation("gui.cancel")));
    }

    private Control textControl(String key) {
        GuiTextField box = new GuiTextField(0, this.fontRenderer, 0, 0, CONTROL_WIDTH, CONTROL_HEIGHT);
        box.setMaxStringLength(32);
        box.setText(currentText(key));
        box.setTextAcceptHandler((editId, text) -> this.draft.set(key, text));
        return new Control(box, () -> box.setText(currentText(key)));
    }

    private String currentText(String key) {
        String raw = this.draft.get(key);
        return raw != null ? raw : "";
    }

    private static String valueLabelKey(Enum<?> value) {
        return SettingsLayout.valueLabelKey(value);
    }

    private void applyTooltip(IGuiEventListener widget, String key) {
        String tooltipKey = SettingsLayout.optionTooltipKey(key);
        if (I18n.hasKey(tooltipKey)) {
            this.hoverTooltips.add(Maps.immutableEntry(widget, new TextComponentTranslation(tooltipKey)));
        }
    }

    private void onBoolChange(String key, boolean value) {
        if (!value && CaptureToggleGuard.whenDisabling(key) != CaptureToggleGuard.NONE) {
            showDisableConfirm(key);
        } else {
            this.draft.set(key, Boolean.toString(value));
        }
    }

    private void showDisableConfirm(String key) {
        String base = "wdl.settings.confirm.capture";
        Minecraft minecraft = Minecraft.getInstance();
        BooleanConsumer choice = confirmed -> {
            if (confirmed) {
                this.draft.set(key, "false");
            }
            minecraft.displayGuiScreen(this);
        };
        minecraft.displayGuiScreen(new WdlCaptureDisableConfirmScreen(choice,
                new TextComponentTranslation(base + ".title",
                        amberComponent(new TextComponentTranslation(SettingsLayout.optionLabelKey(key)))),
                new TextComponentTranslation(SettingsLayout.confirmMessageKey(key)),
                new TextComponentTranslation(base + ".confirm"),
                new TextComponentTranslation("gui.cancel")));
    }

    private void onDefaults() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.displayGuiScreen(new GuiYesNo((confirmed, dialogId) -> {
            if (confirmed) {
                this.draft.revertAllToDefaults();
            }
            minecraft.displayGuiScreen(this);
        }, amberComponent(new TextComponentTranslation("wdl.settings.defaults.title")).getFormattedText(),
                new TextComponentTranslation("wdl.settings.defaults.message").getString(),
                I18n.format("wdl.settings.defaults.confirm"),
                I18n.format("gui.cancel"), 0));
    }

    private void onDiscard() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.displayGuiScreen(new GuiYesNo(
                (confirmed, dialogId) -> minecraft.displayGuiScreen(confirmed ? this.parent
                        : this),
                amberComponent(new TextComponentTranslation("wdl.settings.discard.title")).getFormattedText(),
                new TextComponentTranslation("wdl.settings.discard.message").getString(),
                I18n.format("wdl.settings.discard.confirm"),
                I18n.format("gui.cancel"), 0));
    }

    @Override
    public void close() {
        // Only write when something actually changed: a transient read failure at open seeds the draft from
        // DEFAULTS, so an unconditional close-write would overwrite an intact on-disk config with defaults, and
        // even a clean open+close would needlessly re-canonicalize the file.
        if (this.draft.isDirty()) {
            this.onSave.accept(this.draft.toConfig());
        }
        Minecraft.getInstance().displayGuiScreen(this.parent);
    }

    private static final class Control {
        private final IGuiEventListener widget;
        private final Runnable refresh;

        Control(IGuiEventListener widget, Runnable refresh) {
            this.widget = widget;
            this.refresh = refresh;
        }

        IGuiEventListener widget() {
            return widget;
        }

        Runnable refresh() {
            return refresh;
        }
    }

    private final class SettingsList extends GuiListExtended<SettingsEntry> {
        SettingsList(Minecraft minecraft, int width, int height, int top, int bottom, int itemHeight) {
            super(minecraft, width, height, top, bottom, itemHeight);
        }

        void add(SettingsEntry entry) {
            addEntry(entry);
        }

        @Override
        public int getListWidth() {
            return contentBandWidth();
        }

        @Override
        protected int getScrollBarX() {
            // This band's default is a fixed width/2 + 124 that assumes the 220-wide default row, so with this screen's
            // wider row it lands inside each row and cuts through the controls.
            return this.left + this.width / 2 + getListWidth() / 2 + 10;
        }
    }

    private abstract class SettingsEntry extends GuiListExtended.IGuiListEntry<SettingsEntry> {
        private int contentX;
        private int contentY;
        private int contentWidth;

        @Override
        public void drawEntry(int rowWidth, int rowHeight, int mouseX, int mouseY, boolean hovering,
                float partialTick) {
            this.contentX = getX();
            this.contentY = getY();
            this.contentWidth = rowWidth;
            renderContent(mouseX, mouseY, hovering, partialTick);
        }

        abstract void renderContent(int mouseX, int mouseY, boolean hovering, float partialTick);

        int getContentX() {
            return contentX;
        }

        int getContentY() {
            return contentY;
        }

        int getContentWidth() {
            return contentWidth;
        }
    }

    private final class HeaderRow extends SettingsEntry {
        private final ITextComponent label;

        HeaderRow(String labelKey) {
            this.label = new TextComponentTranslation(labelKey);
        }

        @Override
        public void renderContent(int mouseX, int mouseY, boolean hovering, float partialTick) {
            RenderSurface surface = new RenderSurfaceImpl();
            int textY = getContentY() + (ROW_HEIGHT - fontRenderer.FONT_HEIGHT) / 2 + 2;
            surface.text(fontRenderer, this.label, getContentX(), textY, BrandColors.opaque(BrandColors.AMBER));
        }
    }

    private abstract class ControlRow extends SettingsEntry {
        private final ITextComponent label;
        private final GuiButton revert;
        private final @Nullable String masterKey;

        ControlRow(ITextComponent label, @Nullable String masterKey) {
            this.label = label;
            this.masterKey = masterKey;
            this.revert = new GuiButton(0, 0, 0, REVERT_WIDTH, CONTROL_HEIGHT, "") {
                @Override
                public void onClick(double mouseX, double mouseY) {
                    doRevert();
                    refresh();
                }
            };
            WdlSettingsScreen.this.hoverTooltips.add(
                    Maps.immutableEntry(this.revert, new TextComponentTranslation("wdl.settings.defaults")));
        }

        abstract IGuiEventListener control();

        abstract boolean isModified();

        abstract void doRevert();

        abstract void refresh();

        boolean showsCaptureWarning() {
            return false;
        }

        @Override
        public void renderContent(int mouseX, int mouseY, boolean hovering, float partialTick) {
            RenderSurface surface = new RenderSurfaceImpl();
            IGuiEventListener control = control();
            boolean enabled = this.masterKey == null || draft.getBoolean(this.masterKey);
            int rowX = getContentX();
            int rowTop = getContentY();
            int controlY = rowTop + (ROW_HEIGHT - CONTROL_HEIGHT) / 2;
            int revertX = rowX + getContentWidth() - REVERT_WIDTH;
            int controlX = revertX - GAP - controlWidth(control);

            int textY = rowTop + (ROW_HEIGHT - fontRenderer.FONT_HEIGHT) / 2;
            surface.text(fontRenderer, this.label, rowX, textY, BrandColors.opaque(enabled ? BrandColors.IVORY
                    : BrandColors.GRAY));

            setControlActive(control, enabled);
            setControlPosition(control, controlX, controlY);
            renderControl(control, mouseX, mouseY, partialTick);

            if (showsCaptureWarning()) {
                int glyphY = controlY + (CONTROL_HEIGHT - fontRenderer.FONT_HEIGHT) / 2;
                surface.text(fontRenderer, CAPTURE_WARNING_GLYPH,
                        controlX - GAP - fontRenderer.getStringWidth(CAPTURE_WARNING_GLYPH), glyphY,
                        BrandColors.opaque(BrandColors.AMBER));
            }

            // The revert affordance is shown only when the row differs from its default, hidden otherwise (not grayed).
            boolean modified = isModified();
            this.revert.visible = modified;
            this.revert.enabled = enabled && modified;
            this.revert.x = revertX;
            this.revert.y = controlY;
            this.revert.render(mouseX, mouseY, partialTick);

            // The button carries a blank label so vanilla draws nothing underneath.
            if (modified) {
                int iconColor = BrandColors.opaque(enabled ? BrandColors.WHITE : BrandColors.GRAY);
                // Quarter-brightness of the foreground, matching vanilla FontRenderer's drop-shadow derivation.
                int shadowColor = (iconColor & 0xFCFCFC) >> 2 | (iconColor & 0xFF000000);
                int iconX = revertX + (REVERT_WIDTH - REVERT_ICON_WIDTH) / 2;
                int iconY = controlY + (CONTROL_HEIGHT - 1 - REVERT_ICON_HEIGHT) / 2;
                surface.blitSprite(REVERT_ICON, iconX + 1, iconY + 1,
                        REVERT_ICON_WIDTH, REVERT_ICON_HEIGHT, shadowColor);
                surface.blitSprite(REVERT_ICON, iconX, iconY,
                        REVERT_ICON_WIDTH, REVERT_ICON_HEIGHT, iconColor);
            }
        }

        // The list routes a row click and key to the entry, not to its inner widgets, so the row forwards each to its
        // control (the slider needs the click and release; the seed field needs the keys) and its revert button.
        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return control().mouseClicked(mouseX, mouseY, button) || this.revert.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            boolean handledControl = control().mouseReleased(mouseX, mouseY, button);
            boolean handledRevert = this.revert.mouseReleased(mouseX, mouseY, button);
            return handledControl || handledRevert;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            return control().keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public boolean charTyped(char codePoint, int modifiers) {
            return control().charTyped(codePoint, modifiers);
        }
    }

    private final class OptionRow extends ControlRow {
        private final String key;
        private final IGuiEventListener control;
        private final Runnable refresher;

        OptionRow(String key, IGuiEventListener control, Runnable refresher, @Nullable String masterKey) {
            super(new TextComponentTranslation(SettingsLayout.optionLabelKey(key)), masterKey);
            this.key = key;
            this.control = control;
            this.refresher = refresher;
        }

        @Override
        IGuiEventListener control() {
            return this.control;
        }

        @Override
        boolean isModified() {
            return draft.isModifiedFromDefault(this.key);
        }

        @Override
        boolean showsCaptureWarning() {
            return CaptureToggleGuard.whenDisabling(this.key) == CaptureToggleGuard.CAPTURE
                    && !draft.getBoolean(this.key);
        }

        @Override
        void doRevert() {
            draft.revert(this.key);
        }

        @Override
        void refresh() {
            this.refresher.run();
        }
    }

    private final class GameRuleRow extends ControlRow {
        private final CuratedGameRule rule;
        private final WdlCycleButton<Boolean> toggle;

        GameRuleRow(CuratedGameRule rule) {
            super(new TextComponentTranslation(SettingsLayout.gameRuleLabelKey(rule.id())), "overrideGamerules");
            this.rule = rule;
            this.toggle = new WdlCycleButton<>(0, 0, CONTROL_WIDTH, CONTROL_HEIGHT,
                    ImmutableList.of(Boolean.TRUE, Boolean.FALSE), isOn(),
                    value -> value ? new TextComponentTranslation("options.on")
                            : new TextComponentTranslation("options.off"),
                    (button, value) -> draft.setGameRule(rule.bandId(),
                            value ? rule.enabledValue() : rule.disabledValue(), rule.curatedValue()));
        }

        @Override
        IGuiEventListener control() {
            return this.toggle;
        }

        private boolean isOn() {
            return draft.gameRuleValue(this.rule.bandId(), this.rule.curatedValue()).equals(this.rule.enabledValue());
        }

        @Override
        boolean isModified() {
            return draft.isGameRuleModified(this.rule.bandId(), this.rule.curatedValue());
        }

        @Override
        void doRevert() {
            draft.revertGameRule(this.rule.id());
        }

        @Override
        void refresh() {
            this.toggle.setValue(isOn());
        }
    }

    private abstract class RangeSlider extends GuiButton {
        final String key;
        protected double value;
        private boolean sliding;

        RangeSlider(String key, double initialFraction) {
            super(0, 0, 0, CONTROL_WIDTH, CONTROL_HEIGHT, "");
            this.key = key;
            this.value = initialFraction;
        }

        abstract String currentText();

        abstract double draftFraction();

        protected void updateMessage() {
            this.displayString = new TextComponentTranslation(SettingsLayout.optionValueKey(this.key), currentText())
                    .getString();
        }

        protected void applyValue() {
            draft.set(this.key, currentText());
        }

        void syncFromDraft() {
            this.value = draftFraction();
            updateMessage();
        }

        // The flat button face stands in for the slider groove (getHoverState returning 0 selects the base texture
        // row), and the handle is drawn over it here, matching vanilla's own slider.
        @Override
        protected int getHoverState(boolean hovered) {
            return 0;
        }

        @Override
        protected void renderBg(Minecraft minecraft, int mouseX, int mouseY) {
            if (this.sliding) {
                setValueFromMouse(mouseX);
            }
            minecraft.getTextureManager().bindTexture(BUTTON_TEXTURES);
            GlStateManager.color4f(1.0F, 1.0F, 1.0F, 1.0F);
            int handleX = this.x + (int) (this.value * (this.width - 8));
            this.drawTexturedModalRect(handleX, this.y, 0, 66, 4, 20);
            this.drawTexturedModalRect(handleX + 4, this.y, 196, 66, 4, 20);
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            setValueFromMouse(mouseX);
            this.sliding = true;
        }

        @Override
        public void onRelease(double mouseX, double mouseY) {
            this.sliding = false;
        }

        private void setValueFromMouse(double mouseX) {
            this.value = MathHelper.clamp((mouseX - (this.x + 4)) / (this.width - 8), 0.0, 1.0);
            updateMessage();
            applyValue();
        }
    }

    private final class IntSlider extends RangeSlider {
        private final int min;
        private final int max;

        IntSlider(String key, int min, int max) {
            super(key, fraction(draft.getInteger(key), min, max));
            this.min = min;
            this.max = max;
            updateMessage();
        }

        private int current() {
            return this.min + (int) Math.round(this.value * (this.max - this.min));
        }

        @Override
        String currentText() {
            return Integer.toString(current());
        }

        @Override
        double draftFraction() {
            return fraction(draft.getInteger(this.key), this.min, this.max);
        }
    }

    private final class FloatSlider extends RangeSlider {
        private final float min;
        private final float max;

        FloatSlider(String key, float min, float max) {
            super(key, fraction(draft.getFloat(key), min, max));
            this.min = min;
            this.max = max;
            updateMessage();
        }

        private float current() {
            float raw = (float) (this.min + this.value * (this.max - this.min));
            return Math.round(raw * 10.0f) / 10.0f;
        }

        @Override
        String currentText() {
            return String.format(Locale.ROOT, "%.1f", current());
        }

        @Override
        double draftFraction() {
            return fraction(draft.getFloat(this.key), this.min, this.max);
        }
    }

    private static double fraction(double value, double min, double max) {
        return max == min ? 0.0 : (value - min) / (max - min);
    }

    private static ITextComponent amberComponent(ITextComponent component) {
        component.getStyle().setColor(TextFormatting.GOLD);
        return component;
    }
}
