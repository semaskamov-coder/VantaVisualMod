package org.vanta.visual;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Полностью переписанный ClickGUI в стиле K3dVisuals (Fabric 1.21.11):
 * - Двухпанельное окно: левый сайдбар с плавным бегунком категорий + правая область модулей
 * - Плавная анимация открытия/закрытия, смены вкладок, тумблеров и боковой панели настроек
 * - Поиск по русским и английским названиям/описаниям
 * - Скроллинг колёсиком с обрезкой scissor (карточки никогда не вылезают за рамку)
 * - Интерактивный холст 9x9 для рисования своего прицела
 * - Бинды на СКМ (MMB), сброс бинда на Escape
 */
public class VantaClickGuiScreen extends Screen {

    private static final int[] THEME_COLORS = {
            0xFF7C5CFA, // Violet
            0xFF5E7CFF, // Indigo
            0xFF3FB8FF, // Sky
            0xFF28D6E8, // Cyan
            0xFF3AD69F, // Emerald
            0xFF7BE36B, // Mint
            0xFFF2B94B, // Amber
            0xFFFF8243, // Sunset
            0xFFEC6FA8, // Rose
            0xFFFF526E  // Crimson
    };
    private static final String[] THEME_NAMES = {
            "Фиолетовый", "Индиго", "Небесный", "Циан", "Изумруд",
            "Мятный", "Янтарь", "Закат", "Розовый", "Алый"
    };

    private static int themeIndex = 0;
    private static int accentColor = THEME_COLORS[0];
    private static boolean lightMode = false;

    private static final boolean[][] CUSTOM_CROSSHAIR = createDefaultCrosshair();

    private static boolean[][] createDefaultCrosshair() {
        boolean[][] g = new boolean[9][9];
        g[4][1] = true; g[4][2] = true;
        g[4][6] = true; g[4][7] = true;
        g[1][4] = true; g[2][4] = true;
        g[6][4] = true; g[7][4] = true;
        g[4][4] = true;
        return g;
    }

    public static boolean[][] getCustomCrosshair() { return CUSTOM_CROSSHAIR; }
    public static boolean isLightMode() { return lightMode; }
    public static int getAccentColor() { return accentColor; }

    private static int shellBg()    { return lightMode ? 0xF5F6F8FD : 0xF00B0B12; }
    private static int sideBg()     { return lightMode ? 0xFFECEFF9 : 0xFF10101A; }
    private static int cardBg()     { return lightMode ? 0xFFFFFFFF : 0xFF151524; }
    private static int cardHover()  { return lightMode ? 0xFFF0F3FC : 0xFF1C1C30; }
    private static int pillBg()     { return lightMode ? 0xFFE3E8F6 : 0xFF18182A; }
    private static int borderCol()  { return lightMode ? 0x24181D38 : 0x24FFFFFF; }
    private static int dividerCol() { return lightMode ? 0x1A181D38 : 0x1AFFFFFF; }
    private static int textMain()   { return lightMode ? 0xFF16192B : 0xFFF5F7FF; }
    private static int textMuted()  { return lightMode ? 0xFF565E7C : 0xFF9EA5C4; }
    private static int textDim()    { return lightMode ? 0xFF7B83A1 : 0xFF666D8B; }

    private static final String[] TAB_ICONS  = {"visuals", "hud", "player", "config"};
    private static final String[] TAB_TITLES = {"Визуалы", "Интерфейс", "Игрок", "Темы и конфиги"};

    private static final List<Module> MODULES = createModules();
    private static final List<String> CONFIGS = new ArrayList<>();
    private static String activeConfig = "default";
    private static boolean configsLoaded = false;

    private static int activeTab = 0;
    private float tabIndicatorY = 0f;
    private float gridScroll = 0f;
    private float smoothScroll = 0f;

    private Module selectedModule = null;
    private Module bindingModule = null;
    private float sidePanelAnim = 0f;

    private String searchQuery = "";
    private boolean searchFocused = false;
    private String configInput = "";
    private boolean configInputFocused = false;

    private SliderSetting draggingSlider = null;
    private double sliderBarX = 0;
    private double sliderBarW = 1;

    private long openTimeMs = 0L;
    private long lastFrameMs = 0L;

    public VantaClickGuiScreen() {
        super(Text.literal("VantaVisual"));
        ensureConfigsLoaded();
        tabIndicatorY = activeTab * 29f;
    }

    // ====================== ПУБЛИЧНЫЙ API ======================
    public static String getKeyName(int keyCode) {
        if (keyCode == 0) return "";
        if (keyCode == GLFW.GLFW_KEY_SPACE) return "SPACE";
        if (keyCode == GLFW.GLFW_KEY_LEFT_SHIFT) return "LSHIFT";
        if (keyCode == GLFW.GLFW_KEY_LEFT_CONTROL) return "LCTRL";
        if (keyCode == GLFW.GLFW_KEY_RIGHT_CONTROL) return "RCTRL";
        if (keyCode == GLFW.GLFW_KEY_LEFT_ALT) return "LALT";
        if (keyCode == GLFW.GLFW_KEY_TAB) return "TAB";
        if (keyCode == GLFW.GLFW_KEY_CAPS_LOCK) return "CAPS";
        String n = GLFW.glfwGetKeyName(keyCode, 0);
        if (n != null && !n.isEmpty()) return n.toUpperCase(Locale.ROOT);
        if (keyCode >= GLFW.GLFW_KEY_F1 && keyCode <= GLFW.GLFW_KEY_F12) return "F" + (keyCode - GLFW.GLFW_KEY_F1 + 1);
        return "K" + keyCode;
    }

    public static List<Module> getAllModules() { return MODULES; }

    public static Module findModule(String name) {
        for (Module m : MODULES) {
            if (m.name.equalsIgnoreCase(name)) return m;
        }
        return null;
    }

    public static boolean isEnabled(String name) {
        Module m = findModule(name);
        return m != null && m.enabled;
    }

    public static boolean getBool(String mod, String setting, boolean def) {
        Module m = findModule(mod);
        if (m == null) return def;
        for (Setting s : m.settings) {
            if (s instanceof BoolSetting bs && s.name.equalsIgnoreCase(setting)) return bs.value;
        }
        return def;
    }

    public static double getSlider(String mod, String setting, double def) {
        Module m = findModule(mod);
        if (m == null) return def;
        for (Setting s : m.settings) {
            if (s instanceof SliderSetting ss && s.name.equalsIgnoreCase(setting)) return ss.value;
        }
        return def;
    }

    public static String getMode(String mod, String setting, String def) {
        Module m = findModule(mod);
        if (m == null) return def;
        for (Setting s : m.settings) {
            if (s instanceof ModeSetting ms && s.name.equalsIgnoreCase(setting)) return ms.current();
        }
        return def;
    }

    private static void playClick() {
        if (!isEnabled("Click Sound")) return;
        float vol = (float) getSlider("Click Sound", "Volume", 0.45);
        if (vol <= 0.01f) return;
        MinecraftClient.getInstance().getSoundManager()
                .play(PositionedSoundInstance.ui(SoundEvents.UI_BUTTON_CLICK.value(), 1.15f, vol));
    }

    @Override
    protected void init() {
        long now = System.currentTimeMillis();
        openTimeMs = now;
        lastFrameMs = now;
        draggingSlider = null;
        tabIndicatorY = activeTab * 29f;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void close() {
        bindingModule = null;
        VantaVisualClient.notifyGuiClosed();
        MinecraftClient.getInstance().setScreen(null);
    }

    // ====================== ГЕОМЕТРИЯ ОКНА ======================
    private int sideW() { return 112; }
    private int winW() { return Math.min(520, this.width - 36); }
    private int winH() { return Math.max(250, Math.min(312, this.height - 52)); }
    private int winX() { return (this.width - winW()) / 2; }
    private int winY() { return (this.height - winH()) / 2; }

    private List<Module> visibleModules() {
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        List<Module> list = new ArrayList<>();
        for (Module m : MODULES) {
            if (!q.isEmpty()) {
                if (m.name.toLowerCase(Locale.ROOT).contains(q)
                        || m.desc.toLowerCase(Locale.ROOT).contains(q)) {
                    list.add(m);
                }
            } else if (m.tab == activeTab) {
                list.add(m);
            }
        }
        return list;
    }

    // ====================== ОТРИСОВКА ======================
    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.currentTimeMillis();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000f));
        lastFrameMs = now;

        float t = Math.min(1f, (now - openTimeMs) / 260f);
        float ease = 1f - (float) Math.pow(1f - t, 3);
        int alpha = Math.round(255 * ease);

        // Затемнение фона
        ctx.fill(0, 0, this.width, this.height,
                withAlpha(lightMode ? 0xFF14182E : 0xFF040409, Math.round((lightMode ? 78 : 132) * ease)));

        int ww = winW();
        int wh = winH();
        int wx = winX();
        int wy = winY() + Math.round((1f - ease) * 16f);

        float scale = 0.94f + 0.06f * ease;
        var mat = ctx.getMatrices();
        mat.pushMatrix();
        mat.translate(wx + ww * 0.5f, wy + wh * 0.5f);
        mat.scale(scale, scale);
        mat.translate(-(wx + ww * 0.5f), -(wy + wh * 0.5f));

        // Мягкая тень + корпус окна
        VantaRender.drawRoundedRect(ctx, wx - 4, wy + 5, ww + 8, wh + 4, 16, scaleAlpha(0x60000000, alpha));
        VantaRender.drawRoundedRect(ctx, wx, wy, ww, wh, 13, scaleAlpha(shellBg(), alpha));
        VantaRender.drawRoundedOutline(ctx, wx, wy, ww, wh, 13, scaleAlpha(borderCol(), alpha));

        // Левый сайдбар
        int sw = sideW();
        VantaRender.drawRoundedRect(ctx, wx + 1, wy + 1, sw, wh - 2, 12, scaleAlpha(sideBg(), alpha));
        ctx.fill(wx + sw + 1, wy + 8, wx + sw + 2, wy + wh - 8, scaleAlpha(dividerCol(), alpha));

        renderSidebar(ctx, wx, wy, sw, wh, mouseX, mouseY, alpha, dt);

        // Правая область
        int cx = wx + sw + 12;
        int cw = ww - sw - 22;
        renderTopBar(ctx, cx, wy + 10, cw, mouseX, mouseY, alpha);
        ctx.fill(cx, wy + 38, cx + cw, wy + 39, scaleAlpha(dividerCol(), alpha));

        if (activeTab == 3 && searchQuery.trim().isEmpty()) {
            renderThemesTab(ctx, cx, wy + 48, cw, wh - 58, mouseX, mouseY, alpha);
        } else {
            renderModulesArea(ctx, cx, wy + 46, cw, wh - 56, mouseX, mouseY, alpha, dt);
        }

        // Выезжающая панель настроек справа
        boolean showSide = selectedModule != null && !selectedModule.settings.isEmpty() && activeTab != 3;
        sidePanelAnim = lerp(sidePanelAnim, showSide ? 1f : 0f, Math.min(1f, dt * 15f));
        if (sidePanelAnim > 0.03f && selectedModule != null) {
            int spW = 156;
            int spX = Math.min(this.width - spW - 6, wx + ww + 8) - Math.round((1f - sidePanelAnim) * 14f);
            int spA = Math.round(alpha * sidePanelAnim);
            renderSettingsDrawer(ctx, selectedModule, spX, wy + 10, spW, mouseX, mouseY, spA, dt);
        }

        mat.popMatrix();
        super.render(ctx, mouseX, mouseY, delta);
    }

    private void renderSidebar(DrawContext ctx, int wx, int wy, int sw, int wh,
                               int mouseX, int mouseY, int alpha, float dt) {
        // Логотип + название
        VantaRender.drawLogo(ctx, wx + 12, wy + 13, 18, scaleAlpha(accentColor, alpha));
        VantaRender.drawText(ctx, "VantaVisual", wx + 34, wy + 15.5f, 9.2f, true, scaleAlpha(textMain(), alpha));
        ctx.fill(wx + 12, wy + 41, wx + sw - 12, wy + 42, scaleAlpha(dividerCol(), alpha));

        // Плавный бегунок активной вкладки
        int listY = wy + 52;
        tabIndicatorY = lerp(tabIndicatorY, activeTab * 29f, Math.min(1f, dt * 16f));
        int indY = listY + Math.round(tabIndicatorY);
        VantaRender.drawRoundedRect(ctx, wx + 8, indY, sw - 16, 24, 7, scaleAlpha(withAlpha(accentColor, 48), alpha));
        VantaRender.drawRoundedRect(ctx, wx + 8, indY + 6, 3, 12, 2, scaleAlpha(accentColor, alpha));

        for (int i = 0; i < TAB_ICONS.length; i++) {
            int by = listY + i * 29;
            boolean sel = (i == activeTab);
            boolean hov = isInside(mouseX, mouseY, wx + 8, by, sw - 16, 24);
            VantaRender.drawIcon(ctx, TAB_ICONS[i], wx + 16, by + 6, 12,
                    scaleAlpha(sel ? accentColor : (hov ? textMain() : textMuted()), alpha));
            String shortTitle = i == 3 ? "Темы" : TAB_TITLES[i];
            VantaRender.drawText(ctx, shortTitle, wx + 33, by + 6.5f, 7.8f, sel,
                    scaleAlpha(sel ? textMain() : (hov ? textMain() : textMuted()), alpha));
        }

        // Низ сайдбара: переключатель День/Ночь + счётчик активных модулей
        int activeCount = 0;
        for (Module m : MODULES) if (m.enabled) activeCount++;

        int footY = wy + wh - 34;
        ctx.fill(wx + 12, footY - 6, wx + sw - 12, footY - 5, scaleAlpha(dividerCol(), alpha));
        VantaRender.drawRoundedRect(ctx, wx + 10, footY, sw - 20, 22, 7, scaleAlpha(pillBg(), alpha));
        VantaRender.drawIcon(ctx, lightMode ? "sun" : "moon", wx + 17, footY + 6, 10,
                scaleAlpha(lightMode ? 0xFFF2A93B : accentColor, alpha));
        VantaRender.drawText(ctx, lightMode ? "Светлая" : "Тёмная", wx + 31, footY + 6.2f, 6.8f, true, scaleAlpha(textMain(), alpha));

        VantaRender.drawCenteredText(ctx, "Активно: " + activeCount + "/" + MODULES.size(),
                wx + sw * 0.5f, footY - 17, 6.3f, false, scaleAlpha(textDim(), alpha));
    }

    private void renderTopBar(DrawContext ctx, int x, int y, int w, int mouseX, int mouseY, int alpha) {
        String title = searchQuery.trim().isEmpty() ? TAB_TITLES[activeTab] : "Поиск";
        VantaRender.drawText(ctx, title, x + 2, y + 4.5f, 10.2f, true, scaleAlpha(textMain(), alpha));

        // Поле поиска
        int searchW = 152;
        int sx = x + w - searchW - 26;
        VantaRender.drawRoundedRect(ctx, sx, y + 1, searchW, 20, 8, scaleAlpha(pillBg(), alpha));
        VantaRender.drawRoundedOutline(ctx, sx, y + 1, searchW, 20, 8,
                scaleAlpha(searchFocused ? accentColor : borderCol(), alpha));
        VantaRender.drawIcon(ctx, "search", sx + 7, y + 6, 10, scaleAlpha(textDim(), alpha));
        String txt = searchQuery.isEmpty() && !searchFocused ? "Поиск функций..." : searchQuery;
        if (searchFocused && (System.currentTimeMillis() / 460L) % 2L == 0L) txt = searchQuery + "|";
        VantaRender.drawText(ctx, txt, sx + 21, y + 5.5f, 7.2f, false,
                scaleAlpha(searchQuery.isEmpty() && !searchFocused ? textDim() : textMain(), alpha));

        // Кнопка закрытия
        int bx = x + w - 20;
        boolean hov = isInside(mouseX, mouseY, bx, y + 1, 20, 20);
        VantaRender.drawRoundedRect(ctx, bx, y + 1, 20, 20, 7, scaleAlpha(hov ? 0x55FF4D6D : pillBg(), alpha));
        VantaRender.drawCenteredText(ctx, "×", bx + 10f, y + 3.5f, 10.0f, true,
                scaleAlpha(hov ? 0xFFFF5C7C : textMuted(), alpha));
    }

    private void renderModulesArea(DrawContext ctx, int x, int y, int w, int viewH,
                                   int mouseX, int mouseY, int alpha, float dt) {
        List<Module> list = visibleModules();
        if (list.isEmpty()) {
            VantaRender.drawCenteredText(ctx, "Ничего не найдено", x + w * 0.5f, y + viewH * 0.45f, 8.4f, false, scaleAlpha(textDim(), alpha));
            return;
        }

        int gap = 8;
        int cardW = (w - gap - 6) / 2;
        int cardH = 42;
        int rows = (list.size() + 1) / 2;
        int totalH = rows * (cardH + gap) - gap;
        float maxScroll = Math.max(0f, totalH - viewH);
        gridScroll = Math.max(0f, Math.min(maxScroll, gridScroll));
        smoothScroll = lerp(smoothScroll, gridScroll, Math.min(1f, dt * 16f));

        ctx.enableScissor(x - 2, y - 2, x + w + 2, y + viewH + 2);
        for (int i = 0; i < list.size(); i++) {
            Module m = list.get(i);
            int cx = x + (i % 2) * (cardW + gap);
            int cy = y + (i / 2) * (cardH + gap) - Math.round(smoothScroll);
            if (cy + cardH < y - 6 || cy > y + viewH + 6) continue;

            boolean hov = isInside(mouseX, mouseY, x, y, w, viewH) && isInside(mouseX, mouseY, cx, cy, cardW, cardH);
            boolean sel = (m == selectedModule);
            m.enableAnim = lerp(m.enableAnim, m.enabled ? 1f : 0f, Math.min(1f, dt * 15f));
            m.hoverAnim = lerp(m.hoverAnim, hov ? 1f : 0f, Math.min(1f, dt * 16f));

            int bg = blendColors(cardBg(), cardHover(), m.hoverAnim);
            VantaRender.drawRoundedRect(ctx, cx, cy, cardW, cardH, 9, scaleAlpha(bg, alpha));
            int border = sel ? accentColor : blendColors(dividerCol(), withAlpha(accentColor, 130), m.enableAnim * 0.75f);
            VantaRender.drawRoundedOutline(ctx, cx, cy, cardW, cardH, 9, scaleAlpha(border, alpha));

            // Название + описание + бейдж бинда
            boolean isBinding = (bindingModule == m);
            String title = isBinding ? "Нажми клавишу (ESC — сброс)" : m.name;
            VantaRender.drawText(ctx, title, cx + 10, cy + 7.5f, 8.0f, m.enabled || isBinding,
                    scaleAlpha(isBinding ? accentColor : blendColors(textMuted(), textMain(), Math.max(m.enableAnim, m.hoverAnim * 0.6f)), alpha));
            if (!isBinding) {
                VantaRender.drawText(ctx, m.desc, cx + 10, cy + 22f, 6.2f, false, scaleAlpha(textDim(), alpha));
            }
            if (!isBinding && m.bindKey != 0) {
                String kn = getKeyName(m.bindKey);
                float lw = VantaRender.getTextWidth(title, 8.0f, m.enabled);
                float kw = VantaRender.getTextWidth(kn, 5.6f, true);
                int bx = Math.round(cx + 15 + lw);
                int bw = Math.max(13, Math.round(kw + 7));
                if (bx + bw < cx + cardW - 44) {
                    VantaRender.drawRoundedRect(ctx, bx, cy + 8, bw, 11, 3, scaleAlpha(withAlpha(accentColor, 48), alpha));
                    VantaRender.drawCenteredText(ctx, kn, bx + bw * 0.5f, cy + 9.2f, 5.6f, true, scaleAlpha(accentColor, alpha));
                }
            }

            // Индикатор настроек (•••)
            if (!m.settings.isEmpty()) {
                float dx = cx + cardW - 43;
                int dc = sel ? accentColor : textDim();
                VantaRender.drawCircle(ctx, dx - 3.5f, cy + 14.5f, 1.15f, scaleAlpha(dc, alpha));
                VantaRender.drawCircle(ctx, dx, cy + 14.5f, 1.15f, scaleAlpha(dc, alpha));
                VantaRender.drawCircle(ctx, dx + 3.5f, cy + 14.5f, 1.15f, scaleAlpha(dc, alpha));
            }

            // Тумблер справа
            int tw = 24, th = 12;
            int tx = cx + cardW - tw - 9;
            int ty = cy + 8;
            VantaRender.drawRoundedRect(ctx, tx, ty, tw, th, 6,
                    scaleAlpha(blendColors(lightMode ? 0xFFD2D8EC : 0xFF28253A, accentColor, m.enableAnim), alpha));
            float knobX = tx + 6f + (tw - 12f) * m.enableAnim;
            VantaRender.drawCircle(ctx, knobX, ty + 6f, 4.4f, scaleAlpha(0xFFFFFFFF, alpha));
        }
        ctx.disableScissor();

        // Скроллбар справа
        if (maxScroll > 1f) {
            int trackX = x + w - 2;
            VantaRender.drawRoundedRect(ctx, trackX, y, 3, viewH, 2, scaleAlpha(withAlpha(textMain(), 22), alpha));
            int barH = Math.max(24, Math.round(viewH * (viewH / (float) totalH)));
            int barY = y + Math.round((smoothScroll / maxScroll) * (viewH - barH));
            VantaRender.drawRoundedRect(ctx, trackX, barY, 3, barH, 2, scaleAlpha(withAlpha(accentColor, 190), alpha));
        }
    }

    private void renderSettingsDrawer(DrawContext ctx, Module m, int x, int y, int w,
                                      int mouseX, int mouseY, int alpha, float dt) {
        int h = 38 + m.settingsHeight();
        VantaRender.drawRoundedRect(ctx, x - 2, y + 3, w + 4, h + 2, 13, scaleAlpha(0x55000000, alpha));
        VantaRender.drawRoundedRect(ctx, x, y, w, h, 11, scaleAlpha(shellBg(), alpha));
        VantaRender.drawRoundedOutline(ctx, x, y, w, h, 11, scaleAlpha(borderCol(), alpha));

        VantaRender.drawText(ctx, m.name, x + 12, y + 9, 8.6f, true, scaleAlpha(textMain(), alpha));
        VantaRender.drawText(ctx, "ПКМ закрыть", x + w - 54, y + 11, 5.8f, false, scaleAlpha(textDim(), alpha));
        ctx.fill(x + 10, y + 26, x + w - 10, y + 27, scaleAlpha(dividerCol(), alpha));

        int sy = y + 33;
        int sw = w - 22;
        int sx = x + 11;
        for (Setting s : m.settings) {
            if (s instanceof BoolSetting bs) {
                bs.knobAnim = lerp(bs.knobAnim, bs.value ? 1f : 0f, Math.min(1f, dt * 16f));
                VantaRender.drawText(ctx, bs.name, sx, sy + 3f, 7.4f, false,
                        scaleAlpha(bs.value ? textMain() : textMuted(), alpha));
                int tw = 22, th = 11;
                int tx = sx + sw - tw;
                VantaRender.drawRoundedRect(ctx, tx, sy + 2, tw, th, 5,
                        scaleAlpha(blendColors(lightMode ? 0xFFD2D8EC : 0xFF28253A, accentColor, bs.knobAnim), alpha));
                VantaRender.drawCircle(ctx, tx + 5.5f + (tw - 11f) * bs.knobAnim, sy + 7.5f, 4.0f,
                        scaleAlpha(0xFFFFFFFF, alpha));
                sy += 20;
            } else if (s instanceof SliderSetting ss) {
                VantaRender.drawText(ctx, ss.name, sx, sy + 1f, 7.4f, false, scaleAlpha(textMuted(), alpha));
                String val = String.format(Locale.US, "%.1f", ss.value);
                float vw = VantaRender.getTextWidth(val, 6.6f, true);
                int pw = Math.round(vw + 8);
                VantaRender.drawRoundedRect(ctx, sx + sw - pw, sy, pw, 11, 4,
                        scaleAlpha(withAlpha(accentColor, 200), alpha));
                VantaRender.drawCenteredText(ctx, val, sx + sw - pw * 0.5f, sy + 1.2f, 6.6f, true,
                        scaleAlpha(0xFFFFFFFF, alpha));
                double pct = (ss.value - ss.min) / (ss.max - ss.min);
                int fillW = Math.max(4, (int) Math.round(sw * pct));
                VantaRender.drawRoundedRect(ctx, sx, sy + 16, sw, 4, 2, scaleAlpha(lightMode ? 0xFFD6DCED : 0xFF262238, alpha));
                VantaRender.drawRoundedRect(ctx, sx, sy + 16, fillW, 4, 2, scaleAlpha(accentColor, alpha));
                VantaRender.drawCircle(ctx, sx + fillW, sy + 18, 4.0f, scaleAlpha(0xFFFFFFFF, alpha));
                sy += 27;
            } else if (s instanceof ModeSetting ms) {
                VantaRender.drawText(ctx, ms.name, sx, sy + 3f, 7.4f, false, scaleAlpha(textMuted(), alpha));
                String cur = ms.current();
                int pw = Math.round(VantaRender.getTextWidth(cur, 6.8f, true) + 12);
                VantaRender.drawRoundedRect(ctx, sx + sw - pw, sy + 1, pw, 14, 5,
                        scaleAlpha(withAlpha(accentColor, 68), alpha));
                VantaRender.drawCenteredText(ctx, cur, sx + sw - pw * 0.5f, sy + 3f, 6.8f, true,
                        scaleAlpha(textMain(), alpha));
                sy += 20;
            }
        }

        // Интерактивный холст 9x9 для Crosshair
        if (m.name.equalsIgnoreCase("Crosshair")) {
            sy += 4;
            ctx.fill(sx, sy - 2, sx + sw, sy - 1, scaleAlpha(dividerCol(), alpha));
            VantaRender.drawText(ctx, "Рисунок 9×9", sx, sy + 2f, 7.0f, true, scaleAlpha(textMain(), alpha));
            int clrW = 48;
            int clrX = sx + sw - clrW;
            boolean clrHov = isInside(mouseX, mouseY, clrX, sy + 1, clrW, 13);
            VantaRender.drawRoundedRect(ctx, clrX, sy + 1, clrW, 13, 4,
                    scaleAlpha(clrHov ? withAlpha(accentColor, 185) : pillBg(), alpha));
            VantaRender.drawCenteredText(ctx, "Очистить", clrX + clrW * 0.5f, sy + 3f, 6.1f, true,
                    scaleAlpha(clrHov ? 0xFFFFFFFF : textMuted(), alpha));

            int cell = 11;
            int gridSize = cell * 9;
            int gx = sx + (sw - gridSize) / 2;
            int gy = sy + 19;
            VantaRender.drawRoundedRect(ctx, gx - 3, gy - 3, gridSize + 6, gridSize + 6, 6,
                    scaleAlpha(lightMode ? 0xFFE8ECF7 : 0xFF0E0C17, alpha));
            VantaRender.drawRoundedOutline(ctx, gx - 3, gy - 3, gridSize + 6, gridSize + 6, 6,
                    scaleAlpha(borderCol(), alpha));

            for (int r = 0; r < 9; r++) {
                for (int c = 0; c < 9; c++) {
                    int px = gx + c * cell;
                    int py = gy + r * cell;
                    boolean on = CUSTOM_CROSSHAIR[r][c];
                    boolean hovCell = isInside(mouseX, mouseY, px, py, cell, cell);
                    int fillCol = on ? (lightMode ? 0xFF151828 : accentColor)
                            : (hovCell ? withAlpha(accentColor, 85) : (lightMode ? 0xFFD5DBEC : 0xFF1C182B));
                    ctx.fill(px + 1, py + 1, px + cell - 1, py + cell - 1, scaleAlpha(fillCol, alpha));
                }
            }
        }
    }

    private void renderThemesTab(DrawContext ctx, int x, int y, int w, int h,
                                 int mouseX, int mouseY, int alpha) {
        VantaRender.drawText(ctx, "Цветовая тема", x + 2, y + 2, 8.0f, true, scaleAlpha(textMain(), alpha));
        int cols = 5;
        int cellW = (w - (cols - 1) * 8) / cols;
        for (int i = 0; i < THEME_COLORS.length; i++) {
            int cx = x + (i % cols) * (cellW + 8);
            int cy = y + 20 + (i / cols) * 32;
            boolean sel = (i == themeIndex);
            boolean hov = isInside(mouseX, mouseY, cx, cy, cellW, 25);
            VantaRender.drawRoundedRect(ctx, cx, cy, cellW, 25, 7,
                    scaleAlpha(sel ? withAlpha(THEME_COLORS[i], 55) : (hov ? cardHover() : cardBg()), alpha));
            VantaRender.drawRoundedOutline(ctx, cx, cy, cellW, 25, 7,
                    scaleAlpha(sel ? THEME_COLORS[i] : dividerCol(), alpha));
            VantaRender.drawCircle(ctx, cx + 11, cy + 12.5f, 5.2f, scaleAlpha(THEME_COLORS[i], alpha));
            VantaRender.drawText(ctx, THEME_NAMES[i], cx + 21, cy + 7.5f, 6.2f, sel,
                    scaleAlpha(sel ? textMain() : textMuted(), alpha));
        }

        // Сохранение конфига
        int cfgY = y + 96;
        VantaRender.drawText(ctx, "Конфиги", x + 2, cfgY, 8.0f, true, scaleAlpha(textMain(), alpha));
        int btnW = 64;
        int inputW = w - btnW - 8;
        int inY = cfgY + 18;
        VantaRender.drawRoundedRect(ctx, x, inY, inputW, 22, 6, scaleAlpha(cardBg(), alpha));
        VantaRender.drawRoundedOutline(ctx, x, inY, inputW, 22, 6,
                scaleAlpha(configInputFocused ? accentColor : borderCol(), alpha));
        String txt = configInput.isEmpty() && !configInputFocused ? "Имя нового конфига..." : configInput;
        VantaRender.drawText(ctx, txt, x + 8, inY + 6.5f, 7.2f, false,
                scaleAlpha(configInput.isEmpty() && !configInputFocused ? textDim() : textMain(), alpha));

        int btnX = x + inputW + 8;
        boolean bHov = isInside(mouseX, mouseY, btnX, inY, btnW, 22);
        VantaRender.drawRoundedRect(ctx, btnX, inY, btnW, 22, 6,
                scaleAlpha(bHov ? accentColor : withAlpha(accentColor, 200), alpha));
        VantaRender.drawCenteredText(ctx, "Сохранить", btnX + btnW * 0.5f, inY + 6.5f, 7.0f, true, scaleAlpha(0xFFFFFFFF, alpha));

        int ly = inY + 30;
        for (int i = 0; i < Math.min(5, CONFIGS.size()); i++) {
            String cfg = CONFIGS.get(i);
            boolean active = cfg.equals(activeConfig);
            boolean hov = isInside(mouseX, mouseY, x, ly, w, 20);
            VantaRender.drawRoundedRect(ctx, x, ly, w, 19, 6,
                    scaleAlpha(active ? withAlpha(accentColor, 55) : (hov ? cardHover() : cardBg()), alpha));
            VantaRender.drawText(ctx, cfg, x + 10, ly + 4.5f, 7.4f, active,
                    scaleAlpha(active ? textMain() : textMuted(), alpha));
            if (active) {
                VantaRender.drawText(ctx, "активен", x + w - 42, ly + 5.2f, 6.2f, true, scaleAlpha(accentColor, alpha));
            }
            ly += 22;
        }
    }

    // ====================== ВВОД ======================
    @Override
    public boolean keyPressed(KeyInput input) {
        int key = input.getKeycode();
        if (bindingModule != null) {
            if (input.isEscape() || key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
                bindingModule.bindKey = 0;
            } else if (key != GLFW.GLFW_KEY_RIGHT_SHIFT && key != GLFW.GLFW_KEY_UNKNOWN) {
                bindingModule.bindKey = key;
            } else {
                return true;
            }
            bindingModule = null;
            playClick();
            saveConfig(activeConfig);
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT_SHIFT || input.isEscape()) {
            this.close();
            return true;
        }
        if (searchFocused) {
            if (key == GLFW.GLFW_KEY_BACKSPACE && !searchQuery.isEmpty()) {
                searchQuery = searchQuery.substring(0, searchQuery.length() - 1);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER) { searchFocused = false; return true; }
            return true;
        }
        if (configInputFocused) {
            if (key == GLFW.GLFW_KEY_BACKSPACE && !configInput.isEmpty()) {
                configInput = configInput.substring(0, configInput.length() - 1);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER) { createAndSaveConfig(); return true; }
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public boolean charTyped(CharInput input) {
        if (!input.isValidChar()) return false;
        String ch = input.asString();
        if (searchFocused) {
            if (searchQuery.length() < 22) {
                searchQuery += ch;
                gridScroll = 0f;
            }
            return true;
        }
        if (configInputFocused) {
            if (configInput.length() < 16 && ch.matches("[A-Za-z0-9_-]")) configInput += ch;
            return true;
        }
        return super.charTyped(input);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (activeTab != 3) {
            gridScroll -= (float) verticalAmount * 24f;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        double mx = click.x();
        double my = click.y();
        int button = click.button();

        searchFocused = false;
        configInputFocused = false;

        int wx = winX(), wy = winY(), ww = winW(), wh = winH();
        int sw = sideW();
        int cx = wx + sw + 12;
        int cw = ww - sw - 22;

        // Вкладки сайдбара
        int listY = wy + 52;
        for (int i = 0; i < TAB_ICONS.length; i++) {
            int by = listY + i * 29;
            if (isInside(mx, my, wx + 8, by, sw - 16, 24)) {
                activeTab = i;
                searchQuery = "";
                gridScroll = 0f;
                if (activeTab == 3) selectedModule = null;
                playClick();
                return true;
            }
        }

        // Переключатель День / Ночь внизу сайдбара
        if (isInside(mx, my, wx + 10, wy + wh - 34, sw - 20, 22)) {
            lightMode = !lightMode;
            playClick();
            saveConfig(activeConfig);
            return true;
        }

        // Поиск в шапке
        int searchW = 152;
        int sxSearch = cx + cw - searchW - 26;
        if (isInside(mx, my, sxSearch, wy + 11, searchW, 20)) {
            searchFocused = true;
            return true;
        }

        // Кнопка закрытия
        if (isInside(mx, my, cx + cw - 20, wy + 11, 20, 20)) {
            this.close();
            return true;
        }

        // Выезжающая панель настроек справа
        if (selectedModule != null && !selectedModule.settings.isEmpty() && activeTab != 3) {
            int spW = 156;
            int spX = Math.min(this.width - spW - 6, wx + ww + 8);
            int sy = wy + 10 + 33;
            int sx = spX + 11;
            int swSet = spW - 22;
            for (Setting s : selectedModule.settings) {
                if (s instanceof BoolSetting bs) {
                    if (button == 0 && isInside(mx, my, sx, sy, swSet, 20)) {
                        bs.value = !bs.value;
                        playClick();
                        saveConfig(activeConfig);
                        return true;
                    }
                    sy += 20;
                } else if (s instanceof SliderSetting ss) {
                    if (button == 0 && isInside(mx, my, sx, sy, swSet, 27)) {
                        draggingSlider = ss;
                        sliderBarX = sx;
                        sliderBarW = swSet;
                        ss.setFromMouse(mx, sliderBarX, sliderBarW);
                        return true;
                    }
                    sy += 27;
                } else if (s instanceof ModeSetting ms) {
                    if (button == 0 && isInside(mx, my, sx, sy, swSet, 20)) {
                        ms.next();
                        if (selectedModule.name.equalsIgnoreCase("Watermark")) {
                            VantaHud.resetHudPosition("watermark");
                        }
                        playClick();
                        saveConfig(activeConfig);
                        return true;
                    }
                    sy += 20;
                }
            }
            if (selectedModule.name.equalsIgnoreCase("Crosshair")) {
                sy += 4;
                int clrW = 48;
                int clrX = sx + swSet - clrW;
                if (button == 0 && isInside(mx, my, clrX, sy + 1, clrW, 13)) {
                    for (int r = 0; r < 9; r++) Arrays.fill(CUSTOM_CROSSHAIR[r], false);
                    VantaRender.invalidateCustomCrosshair();
                    playClick();
                    saveConfig(activeConfig);
                    return true;
                }
                int cell = 11;
                int gridSize = cell * 9;
                int gx = sx + (swSet - gridSize) / 2;
                int gy = sy + 19;
                if (isInside(mx, my, gx, gy, gridSize, gridSize)) {
                    int c = Math.max(0, Math.min(8, (int) ((mx - gx) / cell)));
                    int r = Math.max(0, Math.min(8, (int) ((my - gy) / cell)));
                    CUSTOM_CROSSHAIR[r][c] = (button != 1) && !CUSTOM_CROSSHAIR[r][c];
                    VantaRender.invalidateCustomCrosshair();
                    playClick();
                    saveConfig(activeConfig);
                    return true;
                }
            }
        }

        // Вкладка Темы и конфиги
        if (activeTab == 3 && searchQuery.trim().isEmpty()) {
            int tx = cx, ty = wy + 48;
            int cols = 5;
            int cellW = (cw - (cols - 1) * 8) / cols;
            for (int i = 0; i < THEME_COLORS.length; i++) {
                int bx = tx + (i % cols) * (cellW + 8);
                int by = ty + 20 + (i / cols) * 32;
                if (isInside(mx, my, bx, by, cellW, 25)) {
                    themeIndex = i;
                    accentColor = THEME_COLORS[i];
                    playClick();
                    saveConfig(activeConfig);
                    return true;
                }
            }
            int inY = ty + 114;
            int btnW = 64, inputW = cw - btnW - 8;
            if (isInside(mx, my, tx, inY, inputW, 22)) { configInputFocused = true; return true; }
            if (isInside(mx, my, tx + inputW + 8, inY, btnW, 22)) {
                playClick();
                createAndSaveConfig();
                return true;
            }
            int ly = inY + 30;
            for (int i = 0; i < Math.min(5, CONFIGS.size()); i++) {
                if (isInside(mx, my, tx, ly, cw, 19)) {
                    activeConfig = CONFIGS.get(i);
                    loadConfig(activeConfig);
                    playClick();
                    return true;
                }
                ly += 22;
            }
            return true;
        }

        // Сетка карточек модулей
        List<Module> list = visibleModules();
        int gx = cx, gy = wy + 46, gViewH = wh - 56;
        int gap = 8;
        int cardW = (cw - gap - 6) / 2;
        int cardH = 42;
        if (isInside(mx, my, gx, gy, cw, gViewH)) {
            for (int i = 0; i < list.size(); i++) {
                Module m = list.get(i);
                int mxCard = gx + (i % 2) * (cardW + gap);
                int myCard = gy + (i / 2) * (cardH + gap) - Math.round(smoothScroll);
                if (isInside(mx, my, mxCard, myCard, cardW, cardH)) {
                    if (button == 2) {
                        bindingModule = (bindingModule == m) ? null : m;
                        playClick();
                    } else if (button == 1 && !m.settings.isEmpty()) {
                        selectedModule = (selectedModule == m) ? null : m;
                        playClick();
                    } else if (button == 0) {
                        boolean onToggle = mx >= mxCard + cardW - 36;
                        if (onToggle || m.settings.isEmpty()) {
                            m.enabled = !m.enabled;
                        } else {
                            m.enabled = !m.enabled;
                            selectedModule = m;
                        }
                        playClick();
                        VantaHud.pushToast(m.name, m.enabled);
                        saveConfig(activeConfig);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseDragged(Click click, double offsetX, double offsetY) {
        if (draggingSlider != null && click.button() == 0) {
            draggingSlider.setFromMouse(click.x(), sliderBarX, sliderBarW);
            return true;
        }
        return super.mouseDragged(click, offsetX, offsetY);
    }

    @Override
    public boolean mouseReleased(Click click) {
        if (draggingSlider != null) {
            draggingSlider = null;
            saveConfig(activeConfig);
        }
        return super.mouseReleased(click);
    }

    // ====================== КОНФИГИ ======================
    private static Path configDir() {
        return MinecraftClient.getInstance().runDirectory.toPath().resolve("config").resolve("vantavisual");
    }

    private static void ensureConfigsLoaded() {
        if (configsLoaded) return;
        configsLoaded = true;
        CONFIGS.clear();
        try {
            Path dir = configDir();
            if (Files.isDirectory(dir)) {
                try (var stream = Files.list(dir)) {
                    for (Path p : stream.toList()) {
                        String n = p.getFileName().toString();
                        if (n.endsWith(".cfg")) CONFIGS.add(n.substring(0, n.length() - 4));
                    }
                }
            }
        } catch (Exception ignored) {}
        if (CONFIGS.isEmpty()) {
            CONFIGS.add("default");
            saveConfig("default");
        } else {
            activeConfig = CONFIGS.get(0);
            loadConfig(activeConfig);
        }
    }

    private void createAndSaveConfig() {
        String name = configInput.trim();
        if (!name.isEmpty()) {
            CONFIGS.remove(name);
            CONFIGS.add(0, name);
            activeConfig = name;
            saveConfig(name);
        }
        configInput = "";
        configInputFocused = false;
    }

    public static void saveActiveConfigQuiet() { saveConfig(activeConfig); }

    private static void saveConfig(String name) {
        try {
            Path dir = configDir();
            Files.createDirectories(dir);
            StringBuilder sb = new StringBuilder();
            sb.append("theme=").append(themeIndex).append('\n');
            sb.append("light=").append(lightMode).append('\n');
            StringBuilder chBuf = new StringBuilder(81);
            for (int r = 0; r < 9; r++) {
                for (int c = 0; c < 9; c++) chBuf.append(CUSTOM_CROSSHAIR[r][c] ? '1' : '0');
            }
            sb.append("ch=").append(chBuf).append('\n');
            for (Module m : MODULES) {
                sb.append("m.").append(m.name).append('=').append(m.enabled).append('\n');
                if (m.bindKey != 0) sb.append("b.").append(m.name).append('=').append(m.bindKey).append('\n');
                for (Setting s : m.settings) {
                    if (s instanceof BoolSetting bs) {
                        sb.append("s.").append(m.name).append('.').append(s.name).append('=').append(bs.value).append('\n');
                    } else if (s instanceof SliderSetting ss) {
                        sb.append("s.").append(m.name).append('.').append(s.name).append('=').append(String.format(Locale.US, "%.2f", ss.value)).append('\n');
                    } else if (s instanceof ModeSetting ms) {
                        sb.append("s.").append(m.name).append('.').append(s.name).append('=').append(ms.index).append('\n');
                    }
                }
            }
            for (Map.Entry<String, int[]> e : VantaHud.getHudPositions().entrySet()) {
                int[] p = e.getValue();
                sb.append("hud.").append(e.getKey()).append('=').append(p[0]).append(',').append(p[1]).append('\n');
            }
            for (Map.Entry<String, Float> e : VantaHud.getHudScales().entrySet()) {
                sb.append("scale.").append(e.getKey()).append('=').append(String.format(Locale.US, "%.2f", e.getValue())).append('\n');
            }
            Files.writeString(dir.resolve(name + ".cfg"), sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    private static void loadConfig(String name) {
        try {
            Path file = configDir().resolve(name + ".cfg");
            if (!Files.isRegularFile(file)) return;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq), v = line.substring(eq + 1);
                if (k.equals("light")) {
                    lightMode = Boolean.parseBoolean(v);
                } else if (k.equals("ch")) {
                    String s = v.trim();
                    if (s.length() == 81) {
                        for (int i = 0; i < 81; i++) CUSTOM_CROSSHAIR[i / 9][i % 9] = (s.charAt(i) == '1');
                        VantaRender.invalidateCustomCrosshair();
                    }
                } else if (k.equals("theme")) {
                    int idx = Integer.parseInt(v);
                    if (idx >= 0 && idx < THEME_COLORS.length) {
                        themeIndex = idx;
                        accentColor = THEME_COLORS[idx];
                    }
                } else if (k.startsWith("b.")) {
                    Module m = findModule(k.substring(2));
                    if (m != null) m.bindKey = Integer.parseInt(v.trim());
                } else if (k.startsWith("scale.")) {
                    VantaHud.setHudScale(k.substring(6), Float.parseFloat(v.trim()));
                } else if (k.startsWith("hud.")) {
                    String[] parts = v.split(",");
                    if (parts.length == 2) VantaHud.setHudPosition(k.substring(4), Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()));
                } else if (k.startsWith("m.")) {
                    Module m = findModule(k.substring(2));
                    if (m != null) m.enabled = Boolean.parseBoolean(v);
                } else if (k.startsWith("s.")) {
                    String rest = k.substring(2);
                    int dot = rest.indexOf('.');
                    if (dot <= 0) continue;
                    Module m = findModule(rest.substring(0, dot));
                    if (m == null) continue;
                    String sName = rest.substring(dot + 1);
                    for (Setting s : m.settings) {
                        if (!s.name.equals(sName)) continue;
                        if (s instanceof BoolSetting bs) bs.value = Boolean.parseBoolean(v);
                        else if (s instanceof SliderSetting ss) ss.value = Math.max(ss.min, Math.min(ss.max, Double.parseDouble(v)));
                        else if (s instanceof ModeSetting ms) ms.index = Math.floorMod(Integer.parseInt(v), ms.modes.length);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    // ====================== УТИЛИТЫ ======================
    private static boolean isInside(double mx, double my, double x, double y, double w, double h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static int blendColors(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
        return (Math.round(a1 + (a2 - a1) * t) << 24) | (Math.round(r1 + (r2 - r1) * t) << 16)
                | (Math.round(g1 + (g2 - g1) * t) << 8) | Math.round(b1 + (b2 - b1) * t);
    }
    private static int withAlpha(int rgb, int a) { return (Math.max(0, Math.min(255, a)) << 24) | (rgb & 0x00FFFFFF); }
    private static int scaleAlpha(int argb, int screenAlpha) {
        return ((((argb >>> 24) & 0xFF) * screenAlpha / 255) << 24) | (argb & 0x00FFFFFF);
    }

    // ====================== ЧИСТЫЕ РАБОЧИЕ МОДУЛИ (БЕЗ ДУБЛЕЙ И ЧИТОВ) ======================
    private static List<Module> createModules() {
        return List.of(
                // Tab 0: Визуалы
                new Module(0, "Target ESP", "Плавная подсветка цели", true,
                        new ModeSetting("Mode", "Ring", "Pentagram", "Chain", "Comets", "Ghosts", "Crystal", "Garlands", "Skull", "Marker"),
                        new ModeSetting("Color", "Accent", "Rainbow", "Health"),
                        new SliderSetting("Speed", 1.0, 0.3, 2.5),
                        new SliderSetting("Size", 1.0, 0.5, 2.0)),
                new Module(0, "Jump Circles", "Сплошные линии при прыжке", true,
                        new ModeSetting("Style", "Ring", "Double Ring", "Wave", "Hex", "Dots", "Shockwave"),
                        new ModeSetting("Animation", "Out", "InOut", "In"),
                        new SliderSetting("Speed", 1.0, 0.4, 2.0),
                        new SliderSetting("Radius", 1.35, 0.70, 2.60)),
                new Module(0, "Particles", "Партиклы в мире и при ударе", true,
                        new ModeSetting("Where", "Both", "World", "Hit"),
                        new ModeSetting("Style", "Mixed", "Heart", "Star", "Sparkle", "Bolt", "Crown", "Snowflake", "Orb"),
                        new SliderSetting("Amount", 32.0, 10.0, 75.0),
                        new SliderSetting("Size", 1.0, 0.5, 2.0),
                        new SliderSetting("Radius", 8.5, 3.5, 14.0)),
                new Module(0, "Hit Particles", "Отдельные частицы при попадании", true,
                        new ModeSetting("Style", "Mixed", "Star", "Heart", "Sparkle", "Bolt", "Snowflake", "Orb"),
                        new SliderSetting("Amount", 26.0, 6.0, 64.0),
                        new SliderSetting("Size", 1.0, 0.5, 2.0)),
                new Module(0, "Hit Bubbles", "Портал или кольцо при попадании", true,
                        new ModeSetting("Style", "Portal", "Ring", "Double"),
                        new SliderSetting("Size", 1.0, 0.5, 2.0)),
                new Module(0, "Hit Waves", "Расходящиеся волны при попадании", true,
                        new SliderSetting("Intensity", 1.0, 0.25, 2.5),
                        new SliderSetting("Speed", 1.0, 0.4, 2.0)),
                new Module(0, "Fireflies", "Светящиеся частицы вокруг игрока", true,
                        new SliderSetting("Amount", 24.0, 4.0, 64.0),
                        new SliderSetting("Size", 1.0, 0.5, 2.0),
                        new BoolSetting("Random Color", true)),
                new Module(0, "Trails", "Сплошной шлейф за игроком", true,
                        new ModeSetting("Style", "Ribbon", "Heart", "Star", "Sparkle", "Mixed"),
                        new SliderSetting("Length", 60.0, 20.0, 120.0),
                        new SliderSetting("Size", 1.15, 0.6, 2.4),
                        new SliderSetting("Alpha", 0.85, 0.2, 1.0)),
                new Module(0, "Damage Particles", "Цифры урона над целью", true,
                        new SliderSetting("Size", 1.0, 0.6, 1.8),
                        new BoolSetting("Heal Color", true)),
                new Module(0, "Kill Effect", "Фейерверк / взрыв / молния при убийстве", true,
                        new ModeSetting("Style", "Firework", "Explosion", "Lightning"),
                        new SliderSetting("Duration", 1.0, 0.5, 2.0)),
                new Module(0, "Kill Sound", "Звук при устранении цели", true,
                        new ModeSetting("Sound", "Crystal", "Velvet", "Cyber", "Punch", "Glass"),
                        new SliderSetting("Volume", 0.50, 0.0, 1.0)),
                new Module(0, "Hitbox", "Фантомная подсветка 3D хитбокса", true,
                        new ModeSetting("Color", "Accent", "Rainbow", "Health"),
                        new SliderSetting("Width", 2.0, 1.0, 4.0)),
                new Module(0, "Totem Pop", "Вспышка при срабатывании тотема", true,
                        new SliderSetting("Amount", 36.0, 15.0, 60.0),
                        new SliderSetting("Size", 1.1, 0.6, 2.0)),
                new Module(0, "Aspect Ratio", "Растяжение экрана по осям", false,
                        new SliderSetting("Width", 1.00, 0.55, 1.85),
                        new SliderSetting("Height", 1.00, 0.55, 1.85)),
                new Module(0, "Damage Flash", "Мягкая вспышка при уроне", true,
                        new SliderSetting("Intensity", 0.65, 0.2, 1.0)),
                new Module(0, "Hit Sound", "Кастомный звук удара", true,
                        new ModeSetting("Sound", "Velvet", "Crystal", "Cyber", "Punch", "Glass"),
                        new BoolSetting("Crit Only", false),
                        new SliderSetting("Volume", 0.65, 0.0, 1.0)),
                new Module(0, "Click Sound", "Звук нажатий в меню", true,
                        new SliderSetting("Volume", 0.45, 0.0, 1.0)),
                new Module(0, "Notifications", "Уведомления о модулях", true,
                        new SliderSetting("Duration", 2.4, 1.0, 4.0),
                        new ModeSetting("Side", "Right", "Left")),

                // Tab 1: Интерфейс
                new Module(1, "Watermark", "Плашка с ником, FPS и пингом", true,
                        new ModeSetting("Style", "Island", "Left"),
                        new BoolSetting("FPS", true),
                        new BoolSetting("Ping", true),
                        new BoolSetting("Time", true),
                        new BoolSetting("Server", false)),
                new Module(1, "Target HUD", "Карточка цели с головой скина", true,
                        new ModeSetting("Style", "Card", "Compact", "Minimal"),
                        new BoolSetting("Hit Particles", true),
                        new BoolSetting("Distance", true),
                        new BoolSetting("Percent", true)),
                new Module(1, "Crosshair", "Свой прицел (прячет ванильный)", false,
                        new ModeSetting("Style", "Custom", "Cross", "Circle", "Dot"),
                        new SliderSetting("Size", 1.5, 1.0, 4.0),
                        new SliderSetting("Gap", 3.0, 1.0, 8.0),
                        new SliderSetting("Thickness", 1.2, 1.0, 3.0),
                        new BoolSetting("Dynamic", true)),
                new Module(1, "Potions", "Список активных эффектов", true,
                        new BoolSetting("Timer", true)),
                new Module(1, "KeyBinds", "Активные забиндженные модули", false,
                        new BoolSetting("Hide Empty", true)),
                new Module(1, "ArrayList", "Список включённых модулей", false,
                        new ModeSetting("Style", "Bars", "Clean", "Glow")),
                new Module(1, "Totem Bar", "Счётчик тотемов в инвентаре", true,
                        new BoolSetting("Alert Low", true)),
                new Module(1, "Armor HUD", "Броня и прочность", true,
                        new BoolSetting("Percent", true)),
                new Module(1, "Coords", "Координаты и скорость (BPS)", true,
                        new BoolSetting("BPS", true)),
                new Module(1, "KeyStrokes", "Нажатые клавиши движения", false,
                        new BoolSetting("CPS", true)),
                new Module(1, "Inventory HUD", "Мини-сетка инвентаря", false,
                        new BoolSetting("Border", true)),

                // Tab 2: Игрок
                new Module(2, "Auto Sprint", "Автоматический спринт", true,
                        new BoolSetting("Only Forward", true))
        );
    }

    public static final class Module {
        public final int tab;
        public final String name;
        public final String desc;
        public boolean enabled;
        public int bindKey = 0;
        public float enableAnim;
        public float hoverAnim;
        public final List<Setting> settings;

        public Module(int tab, String name, String desc, boolean enabled, Setting... settings) {
            this.tab = tab;
            this.name = name;
            this.desc = desc;
            this.enabled = enabled;
            this.enableAnim = enabled ? 1f : 0f;
            this.settings = Arrays.asList(settings);
        }

        int settingsHeight() {
            int h = 6;
            for (Setting s : settings) h += (s instanceof SliderSetting) ? 27 : 20;
            if (name.equalsIgnoreCase("Crosshair")) h += 124;
            return h;
        }
    }

    public abstract static class Setting {
        public final String name;
        protected Setting(String name) { this.name = name; }
    }

    public static final class BoolSetting extends Setting {
        public boolean value;
        public float knobAnim;
        public BoolSetting(String name, boolean value) {
            super(name);
            this.value = value;
            this.knobAnim = value ? 1f : 0f;
        }
    }

    public static final class SliderSetting extends Setting {
        public double value;
        public final double min, max;
        public SliderSetting(String name, double value, double min, double max) {
            super(name);
            this.value = value;
            this.min = min;
            this.max = max;
        }
        void setFromMouse(double mouseX, double x, double w) {
            double t = Math.max(0.0, Math.min(1.0, (mouseX - x) / w));
            this.value = min + (max - min) * t;
        }
    }

    public static final class ModeSetting extends Setting {
        public final String[] modes;
        public int index = 0;
        public ModeSetting(String name, String... modes) { super(name); this.modes = modes; }
        public String current() { return modes[index]; }
        public void next() { index = (index + 1) % modes.length; }
    }
}