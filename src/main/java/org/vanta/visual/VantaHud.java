package org.vanta.visual;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * VantaVisual Pro v5:
 * - HUD: Drag & Drop ЛКМ в чате + ПКМ-меню настроек прямо в чате + Ctrl+Колёсико масштаб (0.55x..1.85x)
 * - Target HUD: встроенные партиклы при ударе внутри самой карточки + % HP + дистанция + trail bar
 * - Active Modules (KeyBinds): показывает ТОЛЬКО забинженные включённые модули с бейджем клавиши [R]
 * - Jump Circles: 4 стиля (Ring / Wave / Dots / Hex) + строгая per-segment проверка сквозь блоки
 * - Target ESP: улучшенные Orbit (двойное кольцо + шлейфы), Marker (4-угольный прицел), Ghosts (двойная спираль)
 */
public final class VantaHud {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] MIXED_SHAPES = {"heart", "star", "sparkle", "bolt", "snowflake", "crown"};

    private static final List<Toast> TOASTS = new ArrayList<>();
    private static final List<TrailNode> TRAIL_NODES = new ArrayList<>();
    private static final List<WorldOrb> WORLD_ORBS = new ArrayList<>();
    private static final List<HitSpark> HIT_SPARKS = new ArrayList<>();
    private static final List<JumpCircle> JUMP_CIRCLES = new ArrayList<>();
    private static final List<HitBubble> HIT_BUBBLES = new ArrayList<>();
    private static final List<HudSpark> TARGET_HUD_SPARKS = new ArrayList<>();
    private static final List<DamageText> DAMAGE_TEXTS = new ArrayList<>();
    private static final List<WorldOrb> FIREFLIES = new ArrayList<>();
    private static final List<KillFx> KILL_FX = new ArrayList<>();
    private static int smoothTargetId = -1;
    private static double smoothTx = 0, smoothTy = 0, smoothTz = 0;
    private static float totemFlash = 0f;
    private static long totemPopMs = 0L;
    private static float smoothCrosshairGap = 3.0f;
    private static final List<double[]> TARGET_TRAIL = new ArrayList<>();
    private static final Random RNG = new Random();

    // Target HUD & ESP
    private static LivingEntity lastTarget = null;
    private static long lastTargetMs = 0L;
    private static float targetHpSmooth = 1f;
    private static float targetTrailSmooth = 1f;
    private static float targetAlphaAnim = 0f;

    // Damage Flash
    private static float dmgFlashAnim = 0f;
    private static int lastPlayerHurtTime = 0;

    // Drag & Drop + Scale + ПКМ меню в чате
    private static final Map<String, int[]> HUD_POS = new HashMap<>();
    private static final Map<String, Float> HUD_SCALE = new HashMap<>();
    private static final Map<String, int[]> HUD_BOUNDS = new HashMap<>(); // id -> {x, y, scaledW, scaledH}
    private static String draggingId = null;
    private static int dragOffX = 0, dragOffY = 0;
    private static boolean leftWasDown = false;
    private static boolean rightWasDown = false;
    private static String menuHudId = null;
    private static int menuX = 0, menuY = 0;
    private static String lastHoveredId = null;
    private static long lastFrameMs = 0L;

    private VantaHud() {}

    // ===================== ПАЛИТРА DAY / NIGHT =====================
    private static int cardBg()     { return VantaClickGuiScreen.isLightMode() ? 0xEBF4F6FC : 0xDE0D0B14; }
    private static int cardBorder() { return VantaClickGuiScreen.isLightMode() ? 0x26181C32 : 0x36FFFFFF; }
    private static int textMain()   { return VantaClickGuiScreen.isLightMode() ? 0xFF151828 : 0xFFF4F6FF; }
    private static int textMuted()  { return VantaClickGuiScreen.isLightMode() ? 0xFF565E7B : 0xFFA5ACC8; }
    private static int trackBg()    { return VantaClickGuiScreen.isLightMode() ? 0xFFDFE3F0 : 0xFF211E31; }
    private static int particleCore() { return VantaClickGuiScreen.isLightMode() ? 0xFF151828 : 0xFFFFFFFF; }

    // ===================== ПУБЛИЧНЫЙ API =====================
    public static void pushToast(String title, boolean enabled) {
        if (!VantaClickGuiScreen.isEnabled("Notifications")) return;
        TOASTS.add(new Toast(title, enabled, System.currentTimeMillis()));
        if (TOASTS.size() > 4) TOASTS.remove(0);
    }

    public static void addTrailPoint(double x, double y, double z) {
        if (!TRAIL_NODES.isEmpty()) {
            TrailNode last = TRAIL_NODES.get(TRAIL_NODES.size() - 1);
            double dSq = (x - last.x) * (x - last.x) + (y - last.y) * (y - last.y) + (z - last.z) * (z - last.z);
            if (dSq < 0.008) return;
        }
        TRAIL_NODES.add(new TrailNode(x, y, z, System.currentTimeMillis()));
        int maxNodes = (int) Math.max(20, Math.min(120,
                Math.round(VantaClickGuiScreen.getSlider("Trails", "Length", 60.0))));
        while (TRAIL_NODES.size() > maxNodes) TRAIL_NODES.remove(0);
    }

    public static void spawnJumpCircle(double x, double y, double z) {
        JUMP_CIRCLES.add(new JumpCircle(x, y + 0.04, z, System.currentTimeMillis()));
        while (JUMP_CIRCLES.size() > 8) JUMP_CIRCLES.remove(0);
    }

    public static void spawnHitBubble(double x, double y, double z, int color) {
        HIT_BUBBLES.add(new HitBubble(x, y, z, color, System.currentTimeMillis()));
        while (HIT_BUBBLES.size() > 14) HIT_BUBBLES.remove(0);
    }

    public static void spawnHitBurst(double x, double y, double z, int count, int customColor) {
        long now = System.currentTimeMillis();
        String style = VantaClickGuiScreen.getMode("Hit Particles", "Style", VantaClickGuiScreen.getMode("Particles", "Style", "Mixed"));
        float hitSize = (float) Math.max(0.5, Math.min(2.0, VantaClickGuiScreen.getSlider("Hit Particles", "Size", VantaClickGuiScreen.getSlider("Particles", "Size", 1.0))));
        for (int i = 0; i < count; i++) {
            double theta = RNG.nextDouble() * Math.PI * 2.0;
            double phi = (RNG.nextDouble() - 0.30) * Math.PI;
            double speed = 1.4 + RNG.nextDouble() * 3.2;
            double vx = Math.cos(theta) * Math.cos(phi) * speed;
            double vy = 0.65 + Math.abs(Math.sin(phi)) * speed * 0.95;
            double vz = Math.sin(theta) * Math.cos(phi) * speed;
            float size = (0.14f + RNG.nextFloat() * 0.18f) * hitSize;
            String shape = "Mixed".equals(style) ? MIXED_SHAPES[RNG.nextInt(MIXED_SHAPES.length)] : style.toLowerCase(Locale.ROOT);
            HIT_SPARKS.add(new HitSpark(x, y, z, vx, vy, vz, size, shape, customColor, now, 700 + RNG.nextInt(480)));
        }
        while (HIT_SPARKS.size() > 180) HIT_SPARKS.remove(0);
    }

    /** Взрыв сияющих мини-партиклов прямо внутри/вокруг карточки Target HUD при ударе */
    public static void spawnTargetHudBurst(boolean crit) {
        if (!VantaClickGuiScreen.getBool("Target HUD", "Hit Particles", true)) return;
        int col = crit ? 0xFFFFD866 : VantaClickGuiScreen.getAccentColor();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 14; i++) {
            float sx = 12f + RNG.nextFloat() * 142f;
            float sy = 10f + RNG.nextFloat() * 28f;
            double ang = RNG.nextDouble() * Math.PI * 2.0;
            float spd = 22f + RNG.nextFloat() * 48f;
            TARGET_HUD_SPARKS.add(new HudSpark(
                    sx, sy,
                    (float) Math.cos(ang) * spd, (float) Math.sin(ang) * spd - 10f,
                    2.8f + RNG.nextFloat() * 3.4f,
                    RNG.nextFloat() < 0.55f ? "sparkle" : "orb",
                    col, now, 520 + RNG.nextInt(320)
            ));
        }
        while (TARGET_HUD_SPARKS.size() > 48) TARGET_HUD_SPARKS.remove(0);
    }

    /** Обработка Ctrl + колёсико мыши в чате для масштабирования наведённого HUD-элемента */
    public static boolean handleChatScroll(double yOffset) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || !(client.currentScreen instanceof ChatScreen)) return false;
        long handle = client.getWindow().getHandle();
        boolean ctrl = GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
        if (!ctrl || lastHoveredId == null) return false;
        float cur = getScale(lastHoveredId);
        float next = Math.max(0.55f, Math.min(1.85f, cur + (yOffset > 0 ? 0.08f : -0.08f)));
        HUD_SCALE.put(lastHoveredId, next);
        VantaClickGuiScreen.saveActiveConfigQuiet();
        return true;
    }

    public static void setLastTarget(LivingEntity target) {
        if (target != null && target.isAlive()) {
            lastTarget = target;
            lastTargetMs = System.currentTimeMillis();
        }
    }

    public static void spawnDamageNumber(double x, double y, double z, float amount, boolean isCrit) {
        String txt = String.format(Locale.US, amount >= 0 ? "+%.1f" : "%.1f", amount);
        DAMAGE_TEXTS.add(new DamageText(x + (RNG.nextDouble() - 0.5) * 0.4, y, z + (RNG.nextDouble() - 0.5) * 0.4,
                (RNG.nextDouble() - 0.5) * 0.35, 1.35 + RNG.nextDouble() * 0.35, (RNG.nextDouble() - 0.5) * 0.35,
                txt, isCrit, amount >= 0, System.currentTimeMillis()));
    }

    public static void spawnKillEffect(double x, double y, double z, double w, double h) {
        KILL_FX.add(new KillFx(x, y, z, Math.max(0.4, w), Math.max(0.6, h),
                VantaClickGuiScreen.getMode("Kill Effect", "Style", "Firework"), System.currentTimeMillis()));
        spawnHitBurst(x, y + h * 0.5, z, 32, VantaClickGuiScreen.getAccentColor());
    }

    public static void triggerTotemPop(double x, double y, double z) {
        totemFlash = 1.0f;
        totemPopMs = System.currentTimeMillis();
        int amt = (int) Math.max(15, Math.min(60, Math.round(VantaClickGuiScreen.getSlider("Totem Pop", "Amount", 36.0))));
        spawnHitBurst(x, y, z, amt, 0xFFFFD54F);
    }

    public static void clearEffects() {
        TRAIL_NODES.clear(); WORLD_ORBS.clear(); FIREFLIES.clear(); HIT_SPARKS.clear();
        JUMP_CIRCLES.clear(); HIT_BUBBLES.clear(); TARGET_HUD_SPARKS.clear();
        DAMAGE_TEXTS.clear(); FIREFLIES.clear(); KILL_FX.clear(); TARGET_TRAIL.clear();
        smoothTargetId = -1;
    }

    public static void setHudPosition(String id, int x, int y) { HUD_POS.put(id, new int[]{x, y}); }
    public static void resetHudPosition(String id) { HUD_POS.remove(id); }
    public static Map<String, int[]> getHudPositions() { return HUD_POS; }

    public static float getScale(String id) { return HUD_SCALE.getOrDefault(id, 1.0f); }
    public static void setHudScale(String id, float s) { HUD_SCALE.put(id, Math.max(0.55f, Math.min(1.85f, s))); }
    public static Map<String, Float> getHudScales() { return HUD_SCALE; }

    // ===================== ГЛАВНЫЙ РЕНДЕР =====================
    public static void render(DrawContext ctx) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.player == null || client.world == null) return;
        if (client.options.hudHidden) return;

        long now = System.currentTimeMillis();
        float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000f));
        lastFrameMs = now;

        int sw = client.getWindow().getScaledWidth();
        int sh = client.getWindow().getScaledHeight();
        int accent = VantaClickGuiScreen.getAccentColor();
        boolean editingHud = client.currentScreen instanceof ChatScreen;

        if (client.targetedEntity instanceof LivingEntity le && le.isAlive()) {
            lastTarget = le;
            lastTargetMs = now;
        }

        renderWorldVfx(ctx, client, sw, sh, accent, now, dt);
        renderDamageFlash(ctx, client, sw, sh, dt);
        renderTotemPopFlash(ctx, sw, sh, dt);
        if (VantaClickGuiScreen.isEnabled("Crosshair") && client.currentScreen == null) renderCrosshair(ctx, client, sw, sh, accent);

        HUD_BOUNDS.clear();
        int[] mouse = editingHud ? getScaledMouse(client) : null;
        if (!editingHud) {
            draggingId = null;
            menuHudId = null;
            leftWasDown = false;
            rightWasDown = false;
            lastHoveredId = null;
        }

        if (VantaClickGuiScreen.isEnabled("Watermark")) renderWatermark(ctx, client, sw, sh, accent);
        if (VantaClickGuiScreen.isEnabled("Potions")) renderPotions(ctx, client, sw, sh, accent, editingHud);
        if (VantaClickGuiScreen.isEnabled("KeyBinds")) renderKeyBinds(ctx, sw, sh, accent, editingHud);
        if (VantaClickGuiScreen.isEnabled("ArrayList")) renderArrayList(ctx, sw, sh, accent, now, editingHud);
        if (VantaClickGuiScreen.isEnabled("Target HUD")) renderTargetHud(ctx, client, sw, sh, accent, now, dt, editingHud);
        if (VantaClickGuiScreen.isEnabled("Totem Bar")) renderTotemBar(ctx, client, sw, sh, accent);
        if (VantaClickGuiScreen.isEnabled("Armor HUD")) renderArmor(ctx, client, sw, sh, editingHud);
        if (VantaClickGuiScreen.isEnabled("Coords")) renderCoords(ctx, client, sw, sh);
        if (VantaClickGuiScreen.isEnabled("KeyStrokes")) renderKeyStrokes(ctx, client, sw, sh, accent);
        if (VantaClickGuiScreen.isEnabled("Inventory HUD")) renderInventory(ctx, client, sw, sh);

        if (editingHud && mouse != null) {
            handleChatInteractions(ctx, client, sw, sh, mouse[0], mouse[1], accent);
        }

        renderToasts(ctx, sw, sh, accent, now);
    }

    private static void renderTotemPopFlash(DrawContext ctx, int sw, int sh, float dt) {
        if (totemFlash > 0.01f) {
            totemFlash = Math.max(0f, totemFlash - dt * 1.45f);
            int a = Math.round(totemFlash * 105f);
            ctx.fill(0, 0, sw, sh, withAlpha(0xFFFFD54F, a));
            int edge = Math.round(totemFlash * 165f);
            int band = 32;
            ctx.fill(0, 0, sw, band, withAlpha(0xFFFFE066, edge));
            ctx.fill(0, sh - band, sw, sh, withAlpha(0xFFFFE066, edge));
            ctx.fill(0, 0, band, sh, withAlpha(0xFFFFE066, edge));
            ctx.fill(sw - band, 0, sw, sh, withAlpha(0xFFFFE066, edge));
        }
    }

    private static void renderDamageFlash(DrawContext ctx, MinecraftClient client, int sw, int sh, float dt) {
        if (!VantaClickGuiScreen.isEnabled("Damage Flash")) {
            dmgFlashAnim = 0f;
            lastPlayerHurtTime = client.player.hurtTime;
            return;
        }
        int ht = client.player.hurtTime;
        if (ht > lastPlayerHurtTime && ht >= 7) dmgFlashAnim = 1f;
        lastPlayerHurtTime = ht;
        dmgFlashAnim = lerp(dmgFlashAnim, 0f, Math.min(1f, dt * 5.0f));
        if (dmgFlashAnim < 0.02f) return;

        int col = withAlpha(0xFFFF385C, Math.round(dmgFlashAnim * 66f));
        int edge = Math.max(12, Math.round(sh * 0.075f));
        ctx.fill(0, 0, sw, edge, col);
        ctx.fill(0, sh - edge, sw, sh, col);
        ctx.fill(0, edge, edge, sh - edge, col);
        ctx.fill(sw - edge, edge, sw, sh - edge, col);
    }

    // ===================== DRAG & DROP + ПКМ МЕНЮ + ПОДСКАЗКА В ЧАТЕ =====================
    private static int[] getScaledMouse(MinecraftClient client) {
        long handle = client.getWindow().getHandle();
        double[] mx = new double[1], my = new double[1];
        GLFW.glfwGetCursorPos(handle, mx, my);
        return new int[]{
                (int) Math.round(mx[0] * client.getWindow().getScaledWidth() / (double) Math.max(1, client.getWindow().getWidth())),
                (int) Math.round(my[0] * client.getWindow().getScaledHeight() / (double) Math.max(1, client.getWindow().getHeight()))
        };
    }

    private static String hoveredElementId(int mx, int my) {
        String hit = null;
        for (Map.Entry<String, int[]> e : HUD_BOUNDS.entrySet()) {
            int[] b = e.getValue();
            if (mx >= b[0] && mx <= b[0] + b[2] && my >= b[1] && my <= b[1] + b[3]) hit = e.getKey();
        }
        return hit;
    }

    private static void handleChatInteractions(DrawContext ctx, MinecraftClient client, int sw, int sh,
                                               int mx, int my, int accent) {
        long handle = client.getWindow().getHandle();
        boolean leftDown = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean rightDown = GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        boolean leftClicked = leftDown && !leftWasDown;
        boolean rightClicked = rightDown && !rightWasDown;

        String hov = hoveredElementId(mx, my);
        lastHoveredId = hov;

        // 1. Клик по открытому ПКМ-меню настроек HUD
        if (menuHudId != null) {
            boolean consumed = handlePopupMenuClick(mx, my, leftClicked, sw, sh);
            if (!consumed && leftClicked) {
                menuHudId = null;
            }
        }

        // 2. ПКМ по элементу -> открыть меню настроек
        if (rightClicked && hov != null) {
            menuHudId = hov;
            menuX = Math.min(sw - 144, Math.max(6, mx));
            menuY = Math.min(sh - 120, Math.max(6, my));
            draggingId = null;
        }

        // 3. ЛКМ перетаскивание
        if (leftClicked && menuHudId == null && hov != null) {
            int[] b = HUD_BOUNDS.get(hov);
            if (b != null) {
                draggingId = hov;
                dragOffX = mx - b[0];
                dragOffY = my - b[1];
            }
        } else if (leftDown && draggingId != null) {
            int nx = Math.max(2, Math.min(sw - 24, mx - dragOffX));
            int ny = Math.max(2, Math.min(sh - 18, my - dragOffY));
            HUD_POS.put(draggingId, new int[]{nx, ny});
        } else if (!leftDown && draggingId != null) {
            draggingId = null;
            VantaClickGuiScreen.saveActiveConfigQuiet();
        }

        leftWasDown = leftDown;
        rightWasDown = rightDown;

        // Рамки вокруг HUD-элементов
        for (Map.Entry<String, int[]> e : HUD_BOUNDS.entrySet()) {
            String id = e.getKey();
            int[] b = e.getValue();
            boolean active = id.equals(draggingId) || id.equals(menuHudId);
            boolean isHov = id.equals(hov);
            int outline = active ? withAlpha(accent, 235) : (isHov ? withAlpha(accent, 155) : withAlpha(textMain(), 52));
            VantaRender.drawRoundedOutline(ctx, b[0] - 2, b[1] - 2, b[2] + 4, b[3] + 4, 8, outline);
        }

        // Подсказка управления внизу
        String hint = draggingId != null
                ? "Перетаскивание: " + moduleNameForHud(draggingId)
                : (hov != null
                ? moduleNameForHud(hov) + " • ЛКМ: двигать • ПКМ: настройки • Ctrl+Колёсико: " + Math.round(getScale(hov) * 100) + "%"
                : "ЛКМ: двигать • ПКМ: настройки HUD • Ctrl+Колёсико: размер");
        int hw = Math.round(VantaRender.getTextWidth(hint, 6.6f, true) + 18);
        int hx = (sw - hw) / 2, hy = sh - 46;
        VantaRender.drawRoundedRect(ctx, hx, hy, hw, 15, 7, cardBg());
        VantaRender.drawRoundedOutline(ctx, hx, hy, hw, 15, 7, withAlpha(accent, 125));
        VantaRender.drawCenteredText(ctx, hint, hx + hw * 0.5f, hy + 2.8f, 6.6f, true, textMain());

        // Отрисовка ПКМ-меню настроек HUD
        if (menuHudId != null) {
            renderPopupMenu(ctx, accent);
        }
    }

    private static String moduleNameForHud(String id) {
        return switch (id) {
            case "watermark" -> "Watermark";
            case "potions" -> "Potions";
            case "keybinds" -> "KeyBinds";
            case "arraylist" -> "ArrayList";
            case "target" -> "Target HUD";
            case "totem" -> "Totem Bar";
            case "armor" -> "Armor HUD";
            case "coords" -> "Coords";
            case "keystrokes" -> "KeyStrokes";
            case "inventory" -> "Inventory HUD";
            default -> id;
        };
    }

    private static boolean handlePopupMenuClick(int mx, int my, boolean leftClicked, int sw, int sh) {
        if (!leftClicked) return false;
        VantaClickGuiScreen.Module mod = VantaClickGuiScreen.findModule(moduleNameForHud(menuHudId));
        int mw = 138;
        int rowY = menuY + 24;
        if (mod != null) {
            for (VantaClickGuiScreen.Setting s : mod.settings) {
                if (mx >= menuX + 6 && mx <= menuX + mw - 6 && my >= rowY && my <= rowY + 17) {
                    if (s instanceof VantaClickGuiScreen.BoolSetting bs) {
                        bs.value = !bs.value;
                    } else if (s instanceof VantaClickGuiScreen.ModeSetting ms) {
                        ms.next();
                        if ("Watermark".equalsIgnoreCase(mod.name)) resetHudPosition("watermark");
                    }
                    VantaClickGuiScreen.saveActiveConfigQuiet();
                    return true;
                }
                rowY += 18;
            }
        }
        // Кнопки масштаба [-][100%][+]
        if (my >= rowY && my <= rowY + 18) {
            if (mx >= menuX + 8 && mx <= menuX + 36) {
                setHudScale(menuHudId, getScale(menuHudId) - 0.1f);
                VantaClickGuiScreen.saveActiveConfigQuiet();
                return true;
            }
            if (mx >= menuX + 102 && mx <= menuX + mw - 8) {
                setHudScale(menuHudId, getScale(menuHudId) + 0.1f);
                VantaClickGuiScreen.saveActiveConfigQuiet();
                return true;
            }
        }
        rowY += 21;
        // Кнопка Reset
        if (mx >= menuX + 8 && mx <= menuX + mw - 8 && my >= rowY && my <= rowY + 17) {
            HUD_POS.remove(menuHudId);
            HUD_SCALE.remove(menuHudId);
            VantaClickGuiScreen.saveActiveConfigQuiet();
            menuHudId = null;
            return true;
        }
        int totalH = rowY + 24 - menuY;
        return mx >= menuX && mx <= menuX + mw && my >= menuY && my <= menuY + totalH;
    }

    private static void renderPopupMenu(DrawContext ctx, int accent) {
        VantaClickGuiScreen.Module mod = VantaClickGuiScreen.findModule(moduleNameForHud(menuHudId));
        int mw = 138;
        int settingsCount = mod != null ? mod.settings.size() : 0;
        int mh = 24 + settingsCount * 18 + 21 + 23;

        VantaRender.drawRoundedRect(ctx, menuX - 1, menuY + 2, mw + 2, mh, 10, 0x55000000);
        VantaRender.drawRoundedRect(ctx, menuX, menuY, mw, mh, 9, cardBg());
        VantaRender.drawRoundedOutline(ctx, menuX, menuY, mw, mh, 9, withAlpha(accent, 145));
        VantaRender.drawText(ctx, moduleNameForHud(menuHudId), menuX + 9, menuY + 6, 7.6f, true, textMain());
        ctx.fill(menuX + 8, menuY + 19, menuX + mw - 8, menuY + 20, withAlpha(textMain(), 35));

        int ry = menuY + 24;
        if (mod != null) {
            for (VantaClickGuiScreen.Setting s : mod.settings) {
                VantaRender.drawText(ctx, s.name, menuX + 9, ry + 3, 6.9f, false, textMuted());
                if (s instanceof VantaClickGuiScreen.BoolSetting bs) {
                    int col = bs.value ? accent : trackBg();
                    VantaRender.drawRoundedRect(ctx, menuX + mw - 28, ry + 3, 20, 10, 5, col);
                    VantaRender.drawCircle(ctx, menuX + mw - (bs.value ? 13 : 23), ry + 8, 3.6f, 0xFFFFFFFF);
                } else if (s instanceof VantaClickGuiScreen.ModeSetting ms) {
                    String val = ms.current();
                    float vw = VantaRender.getTextWidth(val, 6.6f, true);
                    VantaRender.drawText(ctx, val, menuX + mw - vw - 9, ry + 3.5f, 6.6f, true, accent);
                }
                ry += 18;
            }
        }

        // Строка масштаба
        VantaRender.drawRoundedRect(ctx, menuX + 8, ry, 28, 16, 5, trackBg());
        VantaRender.drawCenteredText(ctx, "-", menuX + 22, ry + 2.5f, 8.0f, true, textMain());
        VantaRender.drawCenteredText(ctx, Math.round(getScale(menuHudId) * 100) + "%", menuX + mw * 0.5f, ry + 3.5f, 6.8f, true, accent);
        VantaRender.drawRoundedRect(ctx, menuX + 102, ry, 28, 16, 5, trackBg());
        VantaRender.drawCenteredText(ctx, "+", menuX + 116, ry + 2.5f, 8.0f, true, textMain());
        ry += 21;

        // Сброс
        VantaRender.drawRoundedRect(ctx, menuX + 8, ry, mw - 16, 16, 5, withAlpha(accent, 42));
        VantaRender.drawCenteredText(ctx, "Сбросить позицию", menuX + mw * 0.5f, ry + 3.2f, 6.6f, true, textMain());
    }

    private static int[] resolvePos(String id, int defX, int defY, int baseW, int baseH, int sw, int sh) {
        float sc = getScale(id);
        int effW = Math.round(baseW * sc);
        int effH = Math.round(baseH * sc);
        int[] saved = HUD_POS.get(id);
        int x = Math.max(2, Math.min(sw - Math.max(16, effW) - 2, saved != null ? saved[0] : defX));
        int y = Math.max(2, Math.min(sh - Math.max(12, effH) - 2, saved != null ? saved[1] : defY));
        HUD_BOUNDS.put(id, new int[]{x, y, effW, effH});
        return new int[]{x, y};
    }

    private static void pushScale(DrawContext ctx, int x, int y, String id) {
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate((float) x, (float) y);
        float s = getScale(id);
        m.scale(s, s);
    }

    private static void popScale(DrawContext ctx) {
        ctx.getMatrices().popMatrix();
    }

    // ===================== 3D VFX + СТРОГАЯ ОККЛЮЗИЯ СКВОЗЬ БЛОКИ =====================
    private static boolean isVisible(MinecraftClient client, Vec3d camPos, double wx, double wy, double wz) {
        HitResult hit = client.world.raycast(new RaycastContext(
                camPos, new Vec3d(wx, wy, wz),
                RaycastContext.ShapeType.VISUAL, RaycastContext.FluidHandling.NONE, client.player
        ));
        return hit.getType() != HitResult.Type.BLOCK;
    }

    private static void renderWorldVfx(DrawContext ctx, MinecraftClient client, int sw, int sh,
                                       int accent, long now, float dt) {
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null) return;
        Vec3d camPos = camera.getCameraPos();
        double yawRad = Math.toRadians(camera.getYaw()), pitchRad = Math.toRadians(camera.getPitch());
        double sinYaw = Math.sin(yawRad), cosYaw = Math.cos(yawRad);
        double sinPitch = Math.sin(pitchRad), cosPitch = Math.cos(pitchRad);

        double fwdX = -sinYaw * cosPitch, fwdY = -sinPitch, fwdZ = cosYaw * cosPitch;
        double rightX = -cosYaw, rightY = 0.0, rightZ = -sinYaw;
        double upX = -sinYaw * sinPitch, upY = cosPitch, upZ = cosYaw * sinPitch;

        double fovDeg = Math.max(30.0, Math.min(120.0, client.options.getFov().getValue()));
        double fovScale = (sh * 0.5) / Math.tan(Math.toRadians(fovDeg * 0.5));
        int accent2 = shiftHue(accent, 0.15f);

        // 1. JUMP CIRCLES (4 стиля + СТРОГАЯ окклюзия каждого сегмента и от центра круга!)
        if (VantaClickGuiScreen.isEnabled("Jump Circles")) {
            float jcSpeed = (float) Math.max(0.4, Math.min(2.0, VantaClickGuiScreen.getSlider("Jump Circles", "Speed", 1.0)));
            long jcLife = Math.round(1150f / jcSpeed);
            String jcAnim = VantaClickGuiScreen.getMode("Jump Circles", "Animation", "InOut");
            JUMP_CIRCLES.removeIf(jc -> now - jc.bornMs > jcLife);
            String style = VantaClickGuiScreen.getMode("Jump Circles", "Style", "Ring");
            float maxRad = (float) Math.max(0.7, Math.min(2.6,
                    VantaClickGuiScreen.getSlider("Jump Circles", "Radius", 1.35)));
            for (JumpCircle jc : JUMP_CIRCLES) {
                float t = Math.min(1f, (now - jc.bornMs) / (float) jcLife);
                float ease;
                if ("InOut".equals(jcAnim)) {
                    ease = t < 0.55f ? (1f - (float) Math.pow(1f - t / 0.55f, 3)) : (1f - (float) Math.pow((t - 0.55f) / 0.45f, 2) * 0.65f);
                } else if ("In".equals(jcAnim)) {
                    ease = (float) Math.pow(1f - t, 3);
                } else {
                    ease = 1f - (float) Math.pow(1f - t, 3);
                }
                float rad = 0.15f + ease * maxRad;
                float alpha = (1f - t) * (t < 0.12f ? t / 0.12f : 1f);
                Vec3d origin = new Vec3d(jc.x, jc.y + 0.08, jc.z);

                int rings = ("Wave".equals(style) || "Double Ring".equals(style)) ? 2 : 1;
                boolean shock = "Shockwave".equals(style);
                int coreCol = particleCore();
                for (int rg = 0; rg < rings; rg++) {
                    float rr = rg == 0 ? rad : Math.max(0.12f, rad * 0.58f);
                    int segs = "Hex".equals(style) ? 6 : 64;
                    double[] prevP = null;
                    double[] firstP = null;
                    for (int i = 0; i <= segs; i++) {
                        double a = (i / (double) segs) * Math.PI * 2.0 + now * 0.0012;
                        double wx = jc.x + Math.cos(a) * rr;
                        double wz = jc.z + Math.sin(a) * rr;
                        double[] p = (isVisible(client, camPos, wx, jc.y, wz) && isVisible(client, origin, wx, jc.y + 0.08, wz))
                                ? project(wx, jc.y, wz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale)
                                : null;
                        if (i == 0) firstP = p;
                        double[] curP = (i == segs) ? firstP : p;
                        if (prevP != null && curP != null) {
                            int col = lerpColor(accent, accent2, 0.5f + 0.5f * (float) Math.sin(a * 2.0));
                            if ("Dots".equals(style)) {
                                if (i % 3 == 0) {
                                    float dx = (float) ((prevP[0] + curP[0]) * 0.5);
                                    float dy = (float) ((prevP[1] + curP[1]) * 0.5);
                                    VantaRender.drawGlow(ctx, dx, dy, 4.0f, withAlpha(col, Math.round(alpha * 135f)));
                                    VantaRender.drawCircle(ctx, dx, dy, 1.8f, withAlpha(coreCol, Math.round(alpha * 235f)));
                                }
                            } else {
                                float cw = shock ? 3.2f : 2.1f;
                                VantaRender.drawGlowLine(ctx, (float) prevP[0], (float) prevP[1], (float) curP[0], (float) curP[1],
                                        cw, withAlpha(col, Math.round(alpha * 135f)), withAlpha(coreCol, Math.round(alpha * 235f)));
                            }
                        }
                        prevP = curP;
                    }
                }
            }
        } else {
            JUMP_CIRCLES.clear();
        }

        // 2. TARGET ESP (плавное отслеживание без лагов 20 TPS + все режимы K3dVisuals)
        if (VantaClickGuiScreen.isEnabled("Target ESP") && lastTarget != null && lastTarget.isAlive()
                && (now - lastTargetMs) < 2800L) {
            String mode = VantaClickGuiScreen.getMode("Target ESP", "Mode", "Ring");
            String colorMode = VantaClickGuiScreen.getMode("Target ESP", "Color", "Accent");
            float tSpeed = (float) Math.max(0.3, Math.min(2.5, VantaClickGuiScreen.getSlider("Target ESP", "Speed", 1.0)));
            float tSize = (float) Math.max(0.5, Math.min(2.0, VantaClickGuiScreen.getSlider("Target ESP", "Size", 1.0)));
            double th = lastTarget.getHeight();

            // Экспоненциальное плавное сглаживание позиции на каждом кадре (без телепортов!)
            if (smoothTargetId != lastTarget.getId()) {
                smoothTargetId = lastTarget.getId();
                smoothTx = lastTarget.getX();
                smoothTy = lastTarget.getY();
                smoothTz = lastTarget.getZ();
                TARGET_TRAIL.clear();
            } else {
                double follow = 1.0 - Math.exp(-dt * 26.0);
                smoothTx += (lastTarget.getX() - smoothTx) * follow;
                smoothTy += (lastTarget.getY() - smoothTy) * follow;
                smoothTz += (lastTarget.getZ() - smoothTz) * follow;
            }
            double tx = smoothTx, ty = smoothTy, tz = smoothTz;
            double midY = ty + th * 0.52;
            TARGET_TRAIL.add(0, new double[]{tx, midY, tz});
            while (TARGET_TRAIL.size() > 14) TARGET_TRAIL.remove(TARGET_TRAIL.size() - 1);

            int baseCol = accent;
            int secCol = accent2;
            if ("Rainbow".equals(colorMode)) {
                baseCol = shiftHue(0xFFFF4D6D, (now * 0.00055f) % 1f);
                secCol = shiftHue(baseCol, 0.25f);
            } else if ("Health".equals(colorMode)) {
                float hpPct = Math.max(0f, Math.min(1f, lastTarget.getHealth() / Math.max(1f, lastTarget.getMaxHealth())));
                baseCol = lerpColor(0xFFFF4D6D, 0xFF3AD69F, hpPct);
                secCol = lerpColor(0xFFFF9B42, 0xFF28D6E8, hpPct);
            }

            if (isVisible(client, camPos, tx, midY, tz)) {
                double tNow = now * 0.001 * tSpeed;
                if ("Marker".equals(mode)) {
                    double[] p = project(tx, midY, tz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (p != null) {
                        float pulse = 0.94f + 0.06f * (float) Math.sin(tNow * 6.0);
                        float r = (float) Math.max(12.0, Math.min(56.0, (0.62 * tSize * pulse * fovScale) / p[2]));
                        VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.05f, withAlpha(baseCol, 45));
                        VantaRender.drawRing(ctx, (float) p[0], (float) p[1], r * 0.8f, withAlpha(baseCol, 190));
                        for (int k = 0; k < 4; k++) {
                            double a = tNow * 2.4 + k * Math.PI * 0.5;
                            float px = (float) (p[0] + Math.cos(a) * r);
                            float py = (float) (p[1] + Math.sin(a) * r);
                            VantaRender.drawGlow(ctx, px, py, r * 0.36f, withAlpha(lerpColor(baseCol, secCol, k % 2), 145));
                            VantaRender.drawShape(ctx, "sparkle", px, py, r * 0.24f, withAlpha(particleCore(), 240));
                        }
                    }
                } else if ("Pentagram".equals(mode)) {
                    double pyBase = ty + 0.08;
                    double rad = 0.78 * tSize;
                    int segs = 48;
                    double[] prevP = null;
                    double[] firstP = null;
                    for (int i = 0; i <= segs; i++) {
                        double a = tNow * 1.6 + (i / (double) segs) * Math.PI * 2.0;
                        double[] p = project(tx + Math.cos(a) * rad, pyBase, tz + Math.sin(a) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (i == 0) firstP = p;
                        double[] curP = (i == segs) ? firstP : p;
                        if (prevP != null && curP != null) {
                            VantaRender.drawGlowLine(ctx, (float) prevP[0], (float) prevP[1], (float) curP[0], (float) curP[1],
                                    1.8f, withAlpha(baseCol, 130), withAlpha(particleCore(), 225));
                        }
                        prevP = curP;
                    }
                    for (int v = 0; v < 5; v++) {
                        double a1 = tNow * 1.6 + v * (Math.PI * 2.0 / 5.0);
                        double a2 = tNow * 1.6 + ((v + 2) % 5) * (Math.PI * 2.0 / 5.0);
                        double[] p1 = project(tx + Math.cos(a1) * rad, pyBase, tz + Math.sin(a1) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        double[] p2 = project(tx + Math.cos(a2) * rad, pyBase, tz + Math.sin(a2) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (p1 != null && p2 != null) {
                            VantaRender.drawGlowLine(ctx, (float) p1[0], (float) p1[1], (float) p2[0], (float) p2[1],
                                    1.9f, withAlpha(secCol, 150), withAlpha(particleCore(), 235));
                        }
                    }
                } else if ("Chain".equals(mode)) {
                    int links = 16;
                    double rad = 0.72 * tSize;
                    for (int i = 0; i < links; i++) {
                        double a = tNow * 2.5 + (i / (double) links) * Math.PI * 2.0;
                        double cy = midY + Math.sin(a * 2.0 + tNow * 1.8) * (th * 0.28);
                        double[] p = project(tx + Math.cos(a) * rad, cy, tz + Math.sin(a) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (p == null) continue;
                        float r = (float) Math.max(2.6, Math.min(16.0, (0.13 * tSize * fovScale) / p[2]));
                        int c = lerpColor(baseCol, secCol, (i % 2 == 0) ? 0f : 1f);
                        VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.45f, withAlpha(c, 130));
                        VantaRender.drawRing(ctx, (float) p[0], (float) p[1], r * 0.85f, withAlpha(c, 225));
                    }
                } else if ("Crystal".equals(mode)) {
                    double bobY = ty + th + 0.55 + Math.sin(tNow * 3.0) * 0.14;
                    double[] p = project(tx, bobY, tz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (p != null) {
                        float r = (float) Math.max(8.0, Math.min(34.0, (0.34 * tSize * fovScale) / p[2]));
                        VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.6f, withAlpha(baseCol, 135));
                        VantaRender.drawShape(ctx, "sparkle", (float) p[0], (float) p[1], r * 1.05f, withAlpha(secCol, 220));
                        VantaRender.drawShape(ctx, "star", (float) p[0], (float) p[1], r * 0.62f, withAlpha(particleCore(), 245));
                    }
                } else if ("Garlands".equals(mode)) {
                    int count = 20;
                    double radius = 0.78 * tSize;
                    double[] prev = null, first = null;
                    for (int n = 0; n <= count; n++) {
                        double angle = tNow * 1.45 + n * Math.PI * 2.0 / count;
                        double y = ty + th * 0.58 + Math.sin(angle * 2.0) * th * 0.16;
                        double x = tx + Math.cos(angle) * radius;
                        double z = tz + Math.sin(angle) * radius;
                        double[] point = project(x, y, z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (n == 0) first = point;
                        double[] current = n == count ? first : point;
                        if (prev != null && current != null) {
                            VantaRender.drawGlowLine(ctx, (float) prev[0], (float) prev[1], (float) current[0], (float) current[1],
                                    1.35f, withAlpha(baseCol, 120), withAlpha(particleCore(), 165));
                        }
                        if (point != null && n < count) {
                            float r = (float) Math.max(2.3, Math.min(13.0, (0.15 * tSize * fovScale) / point[2]));
                            int c = lerpColor(baseCol, secCol, n / (float) count);
                            VantaRender.drawGlow(ctx, (float) point[0], (float) point[1], r * 1.5f, withAlpha(c, 145));
                            VantaRender.drawShape(ctx, n % 2 == 0 ? "sparkle" : "star", (float) point[0], (float) point[1], r, withAlpha(particleCore(), 235));
                        }
                        prev = current;
                    }
                } else if ("Skull".equals(mode)) {
                    double skullY = ty + th + 0.48 + Math.sin(tNow * 2.4) * 0.10;
                    double[] point = project(tx, skullY, tz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (point != null) {
                        float r = (float) Math.max(9.0, Math.min(32.0, (0.34 * tSize * fovScale) / point[2]));
                        int hpCol = lerpColor(0xFFFF5C7C, 0xFFFFFFFF,
                                Math.max(0f, Math.min(1f, lastTarget.getHealth() / Math.max(1f, lastTarget.getMaxHealth()))));
                        VantaRender.drawGlow(ctx, (float) point[0], (float) point[1], r * 1.5f, withAlpha(baseCol, 135));
                        VantaRender.drawRing(ctx, (float) point[0], (float) point[1], r * 0.78f, withAlpha(hpCol, 220));
                        VantaRender.drawCircle(ctx, (float) point[0] - r * 0.24f, (float) point[1] - r * 0.06f, r * 0.11f, withAlpha(0xFF11111A, 245));
                        VantaRender.drawCircle(ctx, (float) point[0] + r * 0.24f, (float) point[1] - r * 0.06f, r * 0.11f, withAlpha(0xFF11111A, 245));
                        VantaRender.drawRoundedRect(ctx, (int) (point[0] - r * 0.23f), (int) (point[1] + r * 0.20f),
                                Math.max(3, (int) (r * 0.46f)), Math.max(2, (int) (r * 0.12f)), 2,
                                withAlpha(0xFF11111A, 230));
                    }
                } else if ("Comets".equals(mode)) {
                    for (int g = 0; g < 3; g++) {
                        double ph = g * (Math.PI * 2.0 / 3.0);
                        int tailLen = Math.min(12, TARGET_TRAIL.size());
                        for (int tr = 0; tr < tailLen; tr++) {
                            double[] hist = TARGET_TRAIL.get(tr);
                            double ang = tNow * 4.2 + ph - tr * 0.28;
                            double rad = 0.72 * tSize;
                            double gx = hist[0] + Math.cos(ang) * rad;
                            double gz = hist[2] + Math.sin(ang) * rad;
                            double gy = hist[1] + Math.sin(tNow * 3.1 + ph - tr * 0.22) * (th * 0.35);
                            double[] p = project(gx, gy, gz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                            if (p == null) continue;
                            float fade = 1f - tr / (float) tailLen;
                            float r = (float) Math.max(2.0, Math.min(18.0, (0.17 * tSize * fade * fovScale) / p[2]));
                            VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.55f, withAlpha(lerpColor(baseCol, secCol, g / 2f), Math.round(fade * 145f)));
                            VantaRender.drawCircle(ctx, (float) p[0], (float) p[1], r * 0.55f, withAlpha(particleCore(), Math.round(fade * 235f)));
                        }
                    }
                } else if ("Ghosts".equals(mode)) {
                    for (int g = 0; g < 3; g++) {
                        double phase = g * (Math.PI * 2.0 / 3.0);
                        for (int tr = 0; tr < 10; tr++) {
                            double ang = tNow * 4.0 + phase - tr * 0.21;
                            double rad = 0.68 * tSize;
                            double gx = tx + Math.cos(ang) * rad;
                            double gz = tz + Math.sin(ang) * rad;
                            double gy = midY + Math.sin(tNow * 3.0 + phase - tr * 0.16) * (th * 0.38);
                            double[] p = project(gx, gy, gz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                            if (p == null) continue;
                            float fade = 1f - tr / 10f;
                            float r = (float) Math.max(2.2, Math.min(20.0, (0.19 * tSize * fade * fovScale) / p[2]));
                            int col = lerpColor(baseCol, secCol, g / 2f);
                            VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.6f, withAlpha(col, Math.round(fade * 140f)));
                            VantaRender.drawCircle(ctx, (float) p[0], (float) p[1], r * 0.52f, withAlpha(particleCore(), Math.round(fade * 230f)));
                        }
                    }
                } else { // Ring — сплошная гладкая неоновая линия БЕЗ точек!
                    double ringY = ty + (0.5 + 0.42 * Math.sin(tNow * 2.2)) * th;
                    double rad = 0.72 * tSize;
                    int segs = 56;
                    double[] prevP = null;
                    double[] firstP = null;
                    for (int i = 0; i <= segs; i++) {
                        double a = (i / (double) segs) * Math.PI * 2.0 + tNow * 1.8;
                        double[] p = project(tx + Math.cos(a) * rad, ringY, tz + Math.sin(a) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (i == 0) firstP = p;
                        double[] curP = (i == segs) ? firstP : p;
                        if (prevP != null && curP != null) {
                            int col = lerpColor(baseCol, secCol, 0.5f + 0.5f * (float) Math.sin(a * 2.0));
                            VantaRender.drawGlowLine(ctx, (float) prevP[0], (float) prevP[1], (float) curP[0], (float) curP[1],
                                    2.1f * tSize, withAlpha(col, 145), withAlpha(particleCore(), 235));
                        }
                        prevP = curP;
                    }
                }
            }
        } else {
            smoothTargetId = -1;
            TARGET_TRAIL.clear();
        }

        // 3. HIT BUBBLES
        if (VantaClickGuiScreen.isEnabled("Hit Bubbles") || VantaClickGuiScreen.isEnabled("Hit Waves")) {
            HIT_BUBBLES.removeIf(hb -> now - hb.bornMs > 780L);
            for (HitBubble hb : HIT_BUBBLES) {
                float t = Math.min(1f, (now - hb.bornMs) / 780f);
                float ease = 1f - (float) Math.pow(1f - t, 3);
                double wy = hb.y + ease * 0.45;
                if (!isVisible(client, camPos, hb.x, wy, hb.z)) continue;
                double[] p = project(hb.x, wy, hb.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                if (p == null) continue;
                float bubbleSize = (float) Math.max(0.5, Math.min(2.0, VantaClickGuiScreen.getSlider("Hit Bubbles", "Size", 1.0)));
                float waveIntensity = VantaClickGuiScreen.isEnabled("Hit Waves")
                        ? (float) Math.max(0.25, Math.min(2.5, VantaClickGuiScreen.getSlider("Hit Waves", "Intensity", 1.0))) : 1.0f;
                float r = (float) Math.max(4.0, Math.min(68.0, ((0.18 + ease * 0.82) * fovScale) / p[2])) * bubbleSize;
                float alpha = 1f - t;
                int col = hb.color != 0 ? hb.color : accent;
                if (VantaClickGuiScreen.isEnabled("Hit Bubbles")) {
                    VantaRender.drawRing(ctx, (float) p[0], (float) p[1], r, withAlpha(col, Math.round(alpha * 225f)));
                    VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 0.9f, withAlpha(col, Math.round(alpha * 70f)));
                    String bubbleStyle = VantaClickGuiScreen.getMode("Hit Bubbles", "Style", "Portal");
                    if ("Double".equals(bubbleStyle) || "Portal".equals(bubbleStyle)) {
                        VantaRender.drawRing(ctx, (float) p[0], (float) p[1], r * 0.62f,
                                withAlpha(shiftHue(col, 0.18f), Math.round(alpha * 175f)));
                    }
                }
                if (VantaClickGuiScreen.isEnabled("Hit Waves")) {
                    float waveSpeed = (float) Math.max(0.4, Math.min(2.0, VantaClickGuiScreen.getSlider("Hit Waves", "Speed", 1.0)));
                    float wavePulse = 0.72f + 0.28f * (float) Math.sin(now * 0.005 * waveSpeed);
                    VantaRender.drawRing(ctx, (float) p[0], (float) p[1], r * (1.05f + 0.45f * waveIntensity) * wavePulse,
                            withAlpha(shiftHue(col, 0.12f), Math.round(alpha * 210f)));
                }
            }
        } else {
            HIT_BUBBLES.clear();
        }

        // 4. TRAILS (настоящая сплошная линия Ribbon БЕЗ шариков!)
        if (VantaClickGuiScreen.isEnabled("Trails")) {
            TRAIL_NODES.removeIf(n -> now - n.createdMs > 1700L);
            String style = VantaClickGuiScreen.getMode("Trails", "Style", "Ribbon");
            float baseSize = (float) Math.max(0.6, Math.min(2.4, VantaClickGuiScreen.getSlider("Trails", "Size", 1.15)));
            float tAlpha = (float) Math.max(0.2, Math.min(1.0, VantaClickGuiScreen.getSlider("Trails", "Alpha", 0.85)));
            if ("Ribbon".equals(style)) {
                double[] heights = {0.14, 0.88, 1.62};
                double[][] prevLayers = new double[heights.length][];
                for (int i = 0; i < TRAIL_NODES.size(); i++) {
                    TrailNode n = TRAIL_NODES.get(i);
                    float life = 1f - Math.min(1f, (now - n.createdMs) / 1700f);
                    if (life <= 0.02f || !isVisible(client, camPos, n.x, n.y + 0.85, n.z)) {
                        for (int h = 0; h < heights.length; h++) prevLayers[h] = null;
                        continue;
                    }
                    int col = lerpColor(accent2, accent, i / (float) Math.max(1, TRAIL_NODES.size() - 1));
                    double[] botP = null, topP = null;
                    for (int h = 0; h < heights.length; h++) {
                        double[] p = project(n.x, n.y + heights[h], n.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (h == 0) botP = p;
                        if (h == 2) topP = p;
                        if (p != null && prevLayers[h] != null) {
                            float lw = Math.max(1.4f, (h == 1 ? 3.2f : 2.1f) * baseSize * life);
                            int gA = Math.round(life * tAlpha * (h == 1 ? 185f : 145f));
                            int cA = Math.round(life * tAlpha * (h == 1 ? 245f : 200f));
                            VantaRender.drawGlowLine(ctx, (float) prevLayers[h][0], (float) prevLayers[h][1], (float) p[0], (float) p[1],
                                    lw, withAlpha(col, gA), withAlpha(particleCore(), cA));
                        }
                        prevLayers[h] = p;
                    }
                    if (i % 3 == 0 && botP != null && topP != null) {
                        VantaRender.drawLine(ctx, (float) botP[0], (float) botP[1], (float) topP[0], (float) topP[1],
                                Math.max(1.0f, 1.4f * baseSize * life), withAlpha(col, Math.round(life * tAlpha * 75f)));
                    }
                }
            } else {
                for (int i = 0; i < TRAIL_NODES.size(); i++) {
                    TrailNode n = TRAIL_NODES.get(i);
                    float life = 1f - Math.min(1f, (now - n.createdMs) / 1700f);
                    if (life <= 0.02f || !isVisible(client, camPos, n.x, n.y + 0.35, n.z)) continue;
                    double[] p = project(n.x, n.y + 0.35, n.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (p == null) continue;
                    float r = (float) Math.min(24.0, Math.max(1.8, (0.17 * baseSize * (0.45 + 0.55 * life) * fovScale) / p[2]));
                    int col = lerpColor(accent2, accent, i / (float) Math.max(1, TRAIL_NODES.size() - 1));
                    VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.4f, withAlpha(col, Math.round(life * tAlpha * 115f)));
                    String shp = switch (style) {
                        case "Heart" -> "heart"; case "Star" -> "star"; case "Sparkle" -> "sparkle";
                        default -> MIXED_SHAPES[i % MIXED_SHAPES.length];
                    };
                    VantaRender.drawShape(ctx, shp, (float) p[0], (float) p[1], r * 0.9f, withAlpha(particleCore(), Math.round(life * tAlpha * 220f)));
                }
            }
        } else {
            TRAIL_NODES.clear();
        }

        // 5. WORLD PARTICLES
        String pWhere = VantaClickGuiScreen.getMode("Particles", "Where", "Both");
        if (VantaClickGuiScreen.isEnabled("Particles") && ("Both".equals(pWhere) || "World".equals(pWhere))) {
            String style = VantaClickGuiScreen.getMode("Particles", "Style", "Mixed");
            int targetCount = (int) Math.max(12, Math.min(80, Math.round(VantaClickGuiScreen.getSlider("Particles", "Amount", 38.0))));
            double radius = Math.max(3.5, Math.min(14.0, VantaClickGuiScreen.getSlider("Particles", "Radius", 8.5)));
            while (WORLD_ORBS.size() < targetCount) {
                double ang = RNG.nextDouble() * Math.PI * 2.0, dist = 1.6 + RNG.nextDouble() * radius;
                WORLD_ORBS.add(new WorldOrb(
                        client.player.getX() + Math.cos(ang) * dist,
                        client.player.getY() + 0.4 + RNG.nextDouble() * 4.4,
                        client.player.getZ() + Math.sin(ang) * dist,
                        (RNG.nextDouble() - 0.5) * 0.48, 0.10 + RNG.nextDouble() * 0.36, (RNG.nextDouble() - 0.5) * 0.48,
                        0.10f + RNG.nextFloat() * 0.14f, RNG.nextFloat() * 6.28f,
                        MIXED_SHAPES[RNG.nextInt(MIXED_SHAPES.length)], now, 3200 + RNG.nextInt(3400)
                ));
            }
            while (WORLD_ORBS.size() > targetCount) WORLD_ORBS.remove(WORLD_ORBS.size() - 1);
            for (int i = WORLD_ORBS.size() - 1; i >= 0; i--) {
                WorldOrb o = WORLD_ORBS.get(i);
                long age = now - o.bornMs;
                if (age > o.lifeMs || o.distSq(client.player.getX(), client.player.getY(), client.player.getZ()) > (radius + 5.0) * (radius + 5.0)) {
                    WORLD_ORBS.remove(i); continue;
                }
                o.x += o.vx * dt + Math.sin(now * 0.0014 + o.phase) * 0.18 * dt;
                o.y += o.vy * dt;
                o.z += o.vz * dt + Math.cos(now * 0.0012 + o.phase) * 0.18 * dt;
                if (!isVisible(client, camPos, o.x, o.y, o.z)) continue;
                double[] p = project(o.x, o.y, o.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                if (p == null) continue;
                float lifeRatio = Math.max(0f, Math.min(1f, age / (float) o.lifeMs));
                float grow = lifeRatio < 0.24f ? (lifeRatio / 0.24f) : (lifeRatio > 0.68f ? (1f - lifeRatio) / 0.32f : 1f);
                float smooth = grow * grow * (3f - 2f * grow); // плавная кубическая анимация появления и исчезновения
                float breathe = 0.90f + 0.10f * (float) Math.sin(now * 0.0036 + o.phase);
                float r = (float) Math.min(28.0, (o.size * smooth * breathe * fovScale) / p[2]);
                if (r < 0.6f || smooth < 0.02f) continue;
                int col = lerpColor(accent, accent2, 0.5f + 0.5f * (float) Math.sin(o.phase + now * 0.001));
                VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.85f, withAlpha(col, Math.round(smooth * 95f)));
                VantaRender.drawShape(ctx, "Mixed".equals(style) ? o.shape : style.toLowerCase(Locale.ROOT),
                        (float) p[0], (float) p[1], r * 1.1f, withAlpha(particleCore(), Math.round(smooth * 235f)));
            }
        } else {
            WORLD_ORBS.clear();
        }

        // 5b. FIREFLIES - lightweight floating particles with bounded count.
        if (VantaClickGuiScreen.isEnabled("Fireflies")) {
            int fireflyCount = (int) Math.max(4, Math.min(64,
                    Math.round(VantaClickGuiScreen.getSlider("Fireflies", "Amount", 24.0))));
            while (FIREFLIES.size() < fireflyCount) {
                double a = RNG.nextDouble() * Math.PI * 2.0;
                double d = 1.8 + RNG.nextDouble() * 5.5;
                FIREFLIES.add(new WorldOrb(
                        client.player.getX() + Math.cos(a) * d,
                        client.player.getY() + 0.5 + RNG.nextDouble() * 3.0,
                        client.player.getZ() + Math.sin(a) * d,
                        (RNG.nextDouble() - 0.5) * 0.16,
                        (RNG.nextDouble() - 0.5) * 0.10,
                        (RNG.nextDouble() - 0.5) * 0.16,
                        0.11f + RNG.nextFloat() * 0.10f, RNG.nextFloat() * 6.28f,
                        "sparkle", now, 7000 + RNG.nextInt(3000)
                ));
            }
            float fireflySize = (float) Math.max(0.5, Math.min(2.0,
                    VantaClickGuiScreen.getSlider("Fireflies", "Size", 1.0)));
            boolean randomFireflyColor = VantaClickGuiScreen.getBool("Fireflies", "Random Color", true);
            for (int i = FIREFLIES.size() - 1; i >= 0; i--) {
                WorldOrb f = FIREFLIES.get(i);
                long age = now - f.bornMs;
                if (age > f.lifeMs || f.distSq(client.player.getX(), client.player.getY(), client.player.getZ()) > 100.0) {
                    FIREFLIES.remove(i);
                    continue;
                }
                f.x += f.vx * dt + Math.sin(now * 0.0014 + f.phase) * 0.16 * dt;
                f.y += f.vy * dt + Math.sin(now * 0.0018 + f.phase) * 0.10 * dt;
                f.z += f.vz * dt + Math.cos(now * 0.0012 + f.phase) * 0.16 * dt;
                if (!isVisible(client, camPos, f.x, f.y, f.z)) continue;
                double[] p = project(f.x, f.y, f.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                if (p == null) continue;
                float lifeFade = age < 500 ? age / 500f : (age > f.lifeMs - 700 ? (f.lifeMs - age) / 700f : 1f);
                float pulse = 0.72f + 0.28f * (float) Math.sin(now * 0.004 + f.phase);
                float r = (float) Math.max(1.2, Math.min(19.0, (f.size * fireflySize * pulse * fovScale) / p[2]));
                int col = randomFireflyColor ? shiftHue(accent, (float) ((f.phase / (Math.PI * 2.0) + now * 0.00004) % 1.0)) : accent;
                VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.85f, withAlpha(col, Math.round(lifeFade * 140f)));
                VantaRender.drawShape(ctx, "sparkle", (float) p[0], (float) p[1], r, withAlpha(particleCore(), Math.round(lifeFade * 245f)));
            }
        } else {
            FIREFLIES.clear();
        }

        // 6. HIT & TOTEM SPARKS
        for (int i = HIT_SPARKS.size() - 1; i >= 0; i--) {
            HitSpark s = HIT_SPARKS.get(i);
            long age = now - s.bornMs;
            if (age > s.lifeMs) { HIT_SPARKS.remove(i); continue; }
            s.x += s.vx * dt; s.y += s.vy * dt; s.z += s.vz * dt;
            s.vx *= Math.pow(0.28, dt); s.vz *= Math.pow(0.28, dt); s.vy -= 4.2 * dt;
            if (!isVisible(client, camPos, s.x, s.y, s.z)) continue;
            double[] p = project(s.x, s.y, s.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
            if (p == null) continue;
            float tLife = Math.max(0f, Math.min(1f, age / (float) s.lifeMs));
            float popIn = tLife < 0.14f ? (1f - (float) Math.pow(1f - tLife / 0.14f, 3)) : 1f;
            float fadeOut = tLife > 0.45f ? (1f - (tLife - 0.45f) / 0.55f) : 1f;
            float smooth = popIn * (fadeOut * fadeOut * (3f - 2f * fadeOut));
            float r = (float) Math.min(26.0, (s.size * (0.25f + 0.85f * smooth) * fovScale) / p[2]);
            if (r < 0.6f || smooth < 0.02f) continue;
            int col = lerpColor(s.customColor != 0 ? s.customColor : accent, 0xFFFFE6FA, tLife * 0.45f);
            VantaRender.drawGlow(ctx, (float) p[0], (float) p[1], r * 1.75f, withAlpha(col, Math.round(smooth * 150f)));
            VantaRender.drawShape(ctx, s.shape, (float) p[0], (float) p[1], r * 1.15f, withAlpha(particleCore(), Math.round(smooth * 245f)));
        }

        // 8. DAMAGE PARTICLES (плавающие цифры урона/хила K3dVisuals)
        if (VantaClickGuiScreen.isEnabled("Damage Particles")) {
            float dSize = (float) Math.max(0.6, Math.min(1.8, VantaClickGuiScreen.getSlider("Damage Particles", "Size", 1.0)));
            boolean healCol = VantaClickGuiScreen.getBool("Damage Particles", "Heal Color", true);
            for (int i = DAMAGE_TEXTS.size() - 1; i >= 0; i--) {
                DamageText dtObj = DAMAGE_TEXTS.get(i);
                long age = now - dtObj.bornMs;
                if (age > 950L) { DAMAGE_TEXTS.remove(i); continue; }
                dtObj.x += dtObj.vx * dt; dtObj.y += dtObj.vy * dt; dtObj.z += dtObj.vz * dt;
                dtObj.vy *= Math.pow(0.18, dt);
                double[] p = project(dtObj.x, dtObj.y, dtObj.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                if (p == null) continue;
                float t = age / 950f;
                float a = t > 0.55f ? (1f - (t - 0.55f) / 0.45f) : 1f;
                int col = dtObj.heal && healCol ? 0xFF3AD69F : (dtObj.crit ? 0xFFFFD866 : 0xFFFF5C7C);
                float fontSz = Math.max(6.5f, Math.min(13.0f, 9.0f * dSize * (dtObj.crit ? 1.18f : 1.0f)));
                VantaRender.drawCenteredText(ctx, dtObj.text, (float) p[0], (float) p[1], fontSz, true, withAlpha(col, Math.round(a * 255f)));
            }
        } else {
            DAMAGE_TEXTS.clear();
        }

        // 9. KILL EFFECT (ветвистая молния / 3D хитбокс)
        if (VantaClickGuiScreen.isEnabled("Kill Effect")) {
            float kDur = (float) Math.max(0.5, Math.min(2.0, VantaClickGuiScreen.getSlider("Kill Effect", "Duration", 1.0)));
            long maxAge = Math.round(900f * kDur);
            for (int i = KILL_FX.size() - 1; i >= 0; i--) {
                KillFx k = KILL_FX.get(i);
                long age = now - k.bornMs;
                if (age > maxAge) { KILL_FX.remove(i); continue; }
                float t = age / (float) maxAge;
                float a = 1f - t * t;
                if ("Lightning".equals(k.style)) {
                    double[] prevP = null;
                    double[][] mainPts = new double[14][];
                    for (int s = 0; s < 14; s++) {
                        double wy = k.y + s * 1.45;
                        double jx = s == 0 ? 0 : Math.sin(s * 3.7 + k.bornMs * 0.013) * (0.25 + s * 0.04);
                        double jz = s == 0 ? 0 : Math.cos(s * 2.9 + k.bornMs * 0.017) * (0.25 + s * 0.04);
                        mainPts[s] = new double[]{k.x + jx, wy, k.z + jz};
                        double[] p = project(k.x + jx, wy, k.z + jz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (p != null && prevP != null) {
                            VantaRender.drawLine(ctx, (float) prevP[0], (float) prevP[1], (float) p[0], (float) p[1],
                                    11.0f * (1f - t * 0.4f), withAlpha(accent, Math.round(a * 115f)));
                            VantaRender.drawGlowLine(ctx, (float) prevP[0], (float) prevP[1], (float) p[0], (float) p[1],
                                    3.6f, withAlpha(accent2, Math.round(a * 215f)), withAlpha(0xFFFFFFFF, Math.round(a * 255f)));
                        }
                        prevP = p;
                    }
                    // Ветви молнии
                    for (int b = 0; b < 4; b++) {
                        int idx = 3 + b * 2;
                        double[] root = mainPts[idx];
                        double ang = b * 1.57 + (k.bornMs % 100) * 0.05;
                        double[] bpPrev = project(root[0], root[1], root[2], camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        for (int bs = 1; bs <= 4; bs++) {
                            double bx = root[0] + Math.cos(ang + bs * 0.35) * bs * 0.48;
                            double by = root[1] - bs * 0.65;
                            double bz = root[2] + Math.sin(ang + bs * 0.35) * bs * 0.48;
                            double[] bp = project(bx, by, bz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                            if (bpPrev != null && bp != null) {
                                VantaRender.drawGlowLine(ctx, (float) bpPrev[0], (float) bpPrev[1], (float) bp[0], (float) bp[1],
                                        1.8f, withAlpha(accent, Math.round(a * 150f)), withAlpha(0xFFFFFFFF, Math.round(a * 220f)));
                            }
                            bpPrev = bp;
                        }
                    }
                    // Кольцо удара на земле
                    double rG = 0.25 + t * 2.1;
                    double[] prevG = null, firstG = null;
                    for (int sg = 0; sg <= 28; sg++) {
                        double ga = (sg / 28.0) * Math.PI * 2.0;
                        double[] gp = project(k.x + Math.cos(ga) * rG, k.y + 0.05, k.z + Math.sin(ga) * rG, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (sg == 0) firstG = gp;
                        double[] curG = sg == 28 ? firstG : gp;
                        if (prevG != null && curG != null) {
                            VantaRender.drawGlowLine(ctx, (float) prevG[0], (float) prevG[1], (float) curG[0], (float) curG[1],
                                    2.2f, withAlpha(accent, Math.round(a * 180f)), withAlpha(0xFFFFFFFF, Math.round(a * 240f)));
                        }
                        prevG = curG;
                    }
                } else if ("Firework".equals(k.style)) {
                    double radius = 0.18 + t * 1.42;
                    double centerY = k.y + k.h * 0.62 + t * 0.58;
                    double[] previous = null;
                    for (int n = 0; n <= 28; n++) {
                        double angle = n * Math.PI * 2.0 / 28.0 + k.bornMs * 0.0007;
                        double bob = Math.sin(angle * 3.0 + t * 5.0) * (0.12 + t * 0.18);
                        double px = k.x + Math.cos(angle) * radius;
                        double py = centerY + bob;
                        double pz = k.z + Math.sin(angle) * radius;
                        double[] point = project(px, py, pz, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (point != null) {
                            float sparkR = (float) Math.max(2.0, Math.min(13.0, (0.17 * fovScale) / point[2]));
                            int sparkCol = shiftHue(accent, (float) (n / 28.0 * 0.35 + t * 0.08));
                            VantaRender.drawGlow(ctx, (float) point[0], (float) point[1], sparkR * 1.65f, withAlpha(sparkCol, Math.round(a * 165f)));
                            VantaRender.drawShape(ctx, n % 3 == 0 ? "star" : "sparkle", (float) point[0], (float) point[1], sparkR, withAlpha(0xFFFFFFFF, Math.round(a * 245f)));
                            if (previous != null && n % 2 == 0) {
                                VantaRender.drawGlowLine(ctx, (float) previous[0], (float) previous[1], (float) point[0], (float) point[1],
                                        1.35f, withAlpha(sparkCol, Math.round(a * 105f)), withAlpha(0xFFFFFFFF, Math.round(a * 160f)));
                            }
                        }
                        previous = point;
                    }
                    double groundRadius = 0.25 + t * 1.65;
                    double[] prevGround = null, firstGround = null;
                    for (int n = 0; n <= 32; n++) {
                        double angle = n * Math.PI * 2.0 / 32.0;
                        double[] point = project(k.x + Math.cos(angle) * groundRadius, k.y + 0.04,
                                k.z + Math.sin(angle) * groundRadius, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                        if (n == 0) firstGround = point;
                        double[] current = n == 32 ? firstGround : point;
                        if (prevGround != null && current != null) {
                            VantaRender.drawGlowLine(ctx, (float) prevGround[0], (float) prevGround[1], (float) current[0], (float) current[1],
                                    1.8f, withAlpha(accent, Math.round(a * 145f)), withAlpha(0xFFFFFFFF, Math.round(a * 195f)));
                        }
                        prevGround = current;
                    }
                } else if ("Explosion".equals(k.style)) {
                    for (int layer = 0; layer < 3; layer++) {
                        double ringRadius = 0.12 + t * (0.72 + layer * 0.37);
                        double ringY = k.y + k.h * (0.28 + layer * 0.22) + Math.sin(t * Math.PI) * 0.18;
                        double[] prev = null, first = null;
                        for (int n = 0; n <= 40; n++) {
                            double angle = n * Math.PI * 2.0 / 40.0 + layer * 0.17;
                            double x = k.x + Math.cos(angle) * ringRadius;
                            double z = k.z + Math.sin(angle) * ringRadius;
                            double[] point = project(x, ringY, z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                            if (n == 0) first = point;
                            double[] current = n == 40 ? first : point;
                            if (prev != null && current != null) {
                                int layerCol = shiftHue(accent, layer * 0.075f);
                                VantaRender.drawGlowLine(ctx, (float) prev[0], (float) prev[1], (float) current[0], (float) current[1],
                                        2.0f + layer * 0.35f, withAlpha(layerCol, Math.round(a * 150f)), withAlpha(0xFFFFFFFF, Math.round(a * 205f)));
                            }
                            prev = current;
                        }
                    }
                    double[] center = project(k.x, k.y + k.h * 0.5, k.z, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (center != null) {
                        float flash = (float) Math.max(2.0, Math.min(34.0, ((0.55 + t * 0.25) * fovScale) / center[2]));
                        VantaRender.drawGlow(ctx, (float) center[0], (float) center[1], flash, withAlpha(accent, Math.round(a * 185f)));
                    }
                } else {
                    double hw = (k.w * 0.52) * (1.0 + t * 0.65);
                    double lift = t * 1.4;
                    drawBox3D(ctx, k.x, k.y + lift, k.z, hw, k.h * (1.0 + t * 0.2),
                            2.4f, withAlpha(accent, Math.round(a * 175f)), withAlpha(0xFFFFFFFF, Math.round(a * 240f)),
                            camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                }
            }
        } else {
            KILL_FX.clear();
        }

        // 10. PHANTOM HITBOX (красивый 3D хитбокс вокруг цели)
        if (VantaClickGuiScreen.isEnabled("Hitbox") && lastTarget != null && lastTarget.isAlive()
                && (now - lastTargetMs) < 3000L && isVisible(client, camPos, smoothTx, smoothTy + lastTarget.getHeight() * 0.5, smoothTz)) {
            String hc = VantaClickGuiScreen.getMode("Hitbox", "Color", "Accent");
            float lw = (float) Math.max(1.0, Math.min(4.0, VantaClickGuiScreen.getSlider("Hitbox", "Width", 2.0)));
            int col = accent;
            if ("Rainbow".equals(hc)) col = shiftHue(0xFFFF4D6D, (now * 0.0006f) % 1f);
            else if ("Health".equals(hc)) {
                float hp = Math.max(0f, Math.min(1f, lastTarget.getHealth() / Math.max(1f, lastTarget.getMaxHealth())));
                col = lerpColor(0xFFFF4D6D, 0xFF3AD69F, hp);
            }
            drawBox3D(ctx, smoothTx, smoothTy, smoothTz, lastTarget.getWidth() * 0.52, lastTarget.getHeight() + 0.04,
                    lw, withAlpha(col, 155), withAlpha(particleCore(), 235),
                    camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
        }

        // 11. TOTEM POP RINGS (привязаны к игроку, отлично видно и от 1-го лица, и в F5!)
        long tpAge = now - totemPopMs;
        if (tpAge >= 0 && tpAge < 950L && VantaClickGuiScreen.isEnabled("Totem Pop")) {
            float t = tpAge / 950f;
            float a = 1f - t;
            double px = client.player.getX(), py = client.player.getY() + 0.9, pz = client.player.getZ();
            for (int ri = 0; ri < 2; ri++) {
                double rad = 0.45 + t * (ri == 0 ? 2.4 : 1.55);
                double ry = py + (ri == 0 ? t * 0.9 : -t * 0.5);
                double[] prevT = null, firstT = null;
                for (int sg = 0; sg <= 36; sg++) {
                    double ga = (sg / 36.0) * Math.PI * 2.0 + t * 3.0;
                    double[] gp = project(px + Math.cos(ga) * rad, ry, pz + Math.sin(ga) * rad, camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
                    if (sg == 0) firstT = gp;
                    double[] curT = sg == 36 ? firstT : gp;
                    if (prevT != null && curT != null) {
                        VantaRender.drawGlowLine(ctx, (float) prevT[0], (float) prevT[1], (float) curT[0], (float) curT[1],
                                2.8f, withAlpha(0xFFFFD54F, Math.round(a * 195f)), withAlpha(0xFFFFFFFF, Math.round(a * 245f)));
                    }
                    prevT = curT;
                }
            }
        }
    }

    private static void drawBox3D(DrawContext ctx, double cx, double minY, double cz, double hw, double h,
                                  float width, int glowCol, int coreCol, Vec3d camPos,
                                  double fwdX, double fwdY, double fwdZ, double rightX, double rightY, double rightZ,
                                  double upX, double upY, double upZ, int sw, int sh, double fovScale) {
        double maxY = minY + h;
        double[][] corners = {
                {cx - hw, minY, cz - hw}, {cx + hw, minY, cz - hw}, {cx + hw, minY, cz + hw}, {cx - hw, minY, cz + hw},
                {cx - hw, maxY, cz - hw}, {cx + hw, maxY, cz - hw}, {cx + hw, maxY, cz + hw}, {cx - hw, maxY, cz + hw}
        };
        double[][] pr = new double[8][];
        for (int i = 0; i < 8; i++) {
            pr[i] = project(corners[i][0], corners[i][1], corners[i][2], camPos, fwdX, fwdY, fwdZ, rightX, rightY, rightZ, upX, upY, upZ, sw, sh, fovScale);
        }
        int[][] edges = {{0,1},{1,2},{2,3},{3,0},{4,5},{5,6},{6,7},{7,4},{0,4},{1,5},{2,6},{3,7}};
        for (int[] e : edges) {
            if (pr[e[0]] != null && pr[e[1]] != null) {
                VantaRender.drawGlowLine(ctx, (float) pr[e[0]][0], (float) pr[e[0]][1],
                        (float) pr[e[1]][0], (float) pr[e[1]][1], width, glowCol, coreCol);
            }
        }
    }
    private static double[] project(double wx, double wy, double wz, Vec3d camPos,
                                    double fwdX, double fwdY, double fwdZ,
                                    double rightX, double rightY, double rightZ,
                                    double upX, double upY, double upZ,
                                    int sw, int sh, double fovScale) {
        double dx = wx - camPos.x, dy = wy - camPos.y, dz = wz - camPos.z;
        double cz = dx * fwdX + dy * fwdY + dz * fwdZ;
        if (cz <= 0.18) return null;
        double sx = sw * 0.5 + ((dx * rightX + dy * rightY + dz * rightZ) / cz) * fovScale;
        double sy = sh * 0.5 - ((dx * upX + dy * upY + dz * upZ) / cz) * fovScale;
        if (sx < -60 || sx > sw + 60 || sy < -60 || sy > sh + 60) return null;
        return new double[]{sx, sy, cz};
    }

    // ===================== HUD ЭЛЕМЕНТЫ (С МАСШТАБОМ Ctrl+Колёсико!) =====================
    private static void renderWatermark(DrawContext ctx, MinecraftClient client, int sw, int sh, int accent) {
        List<String> segs = new ArrayList<>();
        if (VantaClickGuiScreen.getBool("Watermark", "Ping", true)) {
            int ping = 0;
            if (client.getNetworkHandler() != null) {
                PlayerListEntry entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
                if (entry != null) ping = entry.getLatency();
            }
            segs.add(ping + " ms");
        }
        if (VantaClickGuiScreen.getBool("Watermark", "FPS", true)) segs.add(client.getCurrentFps() + " FPS");
        if (VantaClickGuiScreen.getBool("Watermark", "Time", true)) segs.add(LocalTime.now().format(TIME_FMT));
        if (VantaClickGuiScreen.getBool("Watermark", "Server", false) && client.getCurrentServerEntry() != null) {
            segs.add(client.getCurrentServerEntry().address);
        }

        String brand = "VantaVisual";
        float totalW = 28 + VantaRender.getTextWidth(brand, 8.0f, true);
        for (String s : segs) totalW += 11 + VantaRender.getTextWidth(s, 7.1f, true);
        int w = Math.round(totalW + 8), h = 21;
        String style = VantaClickGuiScreen.getMode("Watermark", "Style", "Island");
        int[] pos = resolvePos("watermark", "Left".equals(style) ? 10 : (sw - w) / 2, 9, w, h, sw, sh);

        pushScale(ctx, pos[0], pos[1], "watermark");
        VantaRender.drawRoundedRect(ctx, -1, 2, w + 2, h, 10, 0x35000000);
        VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 10, cardBg());
        VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 10, cardBorder());
        VantaRender.drawLogo(ctx, 7, 4, 13, accent);
        VantaRender.drawText(ctx, brand, 23, 4.5f, 8.0f, true, textMain());
        float cx = 28 + VantaRender.getTextWidth(brand, 8.0f, true);
        int sepCol = withAlpha(textMain(), 48);
        for (String s : segs) {
            ctx.fill(Math.round(cx), 5, Math.round(cx) + 1, h - 5, sepCol);
            cx += 6;
            VantaRender.drawText(ctx, s, cx, 5.3f, 7.1f, true, s.endsWith("FPS") ? accent : textMuted());
            cx += VantaRender.getTextWidth(s, 7.1f, true) + 5;
        }
        popScale(ctx);
    }

    /** Active Modules (KeyBinds): показывает ТОЛЬКО забинженные включённые модули */
    private static void renderKeyBinds(DrawContext ctx, int sw, int sh, int accent, boolean edit) {
        List<VantaClickGuiScreen.Module> bound = new ArrayList<>();
        for (VantaClickGuiScreen.Module m : VantaClickGuiScreen.getAllModules()) {
            if (m.enabled && m.bindKey != 0) bound.add(m);
        }
        if (bound.isEmpty() && !edit) return;
        int rows = Math.max(1, bound.size());
        int cardW = 128, rowH = 14, cardH = 22 + rows * rowH;
        int[] pos = resolvePos("keybinds", 10, 128, cardW, cardH, sw, sh);

        pushScale(ctx, pos[0], pos[1], "keybinds");
        VantaRender.drawRoundedRect(ctx, -1, 2, cardW + 2, cardH, 9, 0x35000000);
        VantaRender.drawRoundedRect(ctx, 0, 0, cardW, cardH, 8, cardBg());
        VantaRender.drawRoundedOutline(ctx, 0, 0, cardW, cardH, 8, cardBorder());
        VantaRender.drawText(ctx, "KeyBinds", 9, 5, 7.4f, true, textMain());
        ctx.fill(8, 18, cardW - 8, 19, withAlpha(textMain(), 34));

        if (bound.isEmpty()) {
            VantaRender.drawText(ctx, "СКМ в GUI = бинд", 9, 23, 6.6f, false, textMuted());
        } else {
            int ry = 21;
            for (VantaClickGuiScreen.Module m : bound) {
                VantaRender.drawCircle(ctx, 11, ry + 6.2f, 2.2f, accent);
                VantaRender.drawText(ctx, m.name, 17, ry + 1.5f, 6.9f, false, textMain());
                String key = VantaClickGuiScreen.getKeyName(m.bindKey);
                float kw = VantaRender.getTextWidth(key, 6.0f, true);
                int badgeW = Math.max(14, Math.round(kw + 8));
                VantaRender.drawRoundedRect(ctx, cardW - badgeW - 7, ry + 1, badgeW, 11, 3, withAlpha(accent, 48));
                VantaRender.drawCenteredText(ctx, key, cardW - badgeW * 0.5f - 7, ry + 2.2f, 6.0f, true, accent);
                ry += rowH;
            }
        }
        popScale(ctx);
    }

    private static void renderPotions(DrawContext ctx, MinecraftClient client, int sw, int sh, int accent, boolean edit) {
        var effects = client.player.getStatusEffects();
        if (effects.isEmpty() && !edit) return;
        int rows = effects.isEmpty() ? 1 : effects.size();
        int rowH = 15, cardH = 22 + rows * rowH, cardW = 124;
        int[] pos = resolvePos("potions", 10, 44, cardW, cardH, sw, sh);

        pushScale(ctx, pos[0], pos[1], "potions");
        VantaRender.drawRoundedRect(ctx, -1, 2, cardW + 2, cardH, 9, 0x35000000);
        VantaRender.drawRoundedRect(ctx, 0, 0, cardW, cardH, 8, cardBg());
        VantaRender.drawRoundedOutline(ctx, 0, 0, cardW, cardH, 8, cardBorder());
        VantaRender.drawText(ctx, "Potions", 9, 5, 7.6f, true, textMain());
        ctx.fill(8, 18, cardW - 8, 19, withAlpha(textMain(), 34));

        if (effects.isEmpty()) {
            VantaRender.drawText(ctx, "Нет эффектов", 9, 23, 6.9f, false, textMuted());
        } else {
            int ry = 21;
            for (StatusEffectInstance ef : effects) {
                String name = ef.getEffectType().value().getName().getString();
                if (ef.getAmplifier() > 0) name += " " + (ef.getAmplifier() + 1);
                int sec = Math.max(0, ef.getDuration() / 20);
                String time = (sec / 60) + ":" + String.format(Locale.ROOT, "%02d", sec % 60);
                int color = 0xFF000000 | ef.getEffectType().value().getColor();
                VantaRender.drawGlow(ctx, 11, ry + 6.5f, 5.2f, withAlpha(color, 110));
                VantaRender.drawCircle(ctx, 11, ry + 6.5f, 2.5f, color);
                VantaRender.drawText(ctx, name, 18, ry + 1.5f, 7.0f, false, textMain());
                float tw = VantaRender.getTextWidth(time, 6.9f, true);
                boolean low = sec <= 10;
                int tCol = low && ((System.currentTimeMillis() / 300L) % 2L == 0L) ? 0xFFFF4D6D : (low ? 0xFFFF8EA4 : accent);
                VantaRender.drawText(ctx, time, cardW - tw - 8, ry + 1.5f, 6.9f, true, tCol);
                ry += rowH;
            }
        }
        popScale(ctx);
    }

    private static void renderCrosshair(DrawContext ctx, MinecraftClient client, int sw, int sh, int accent) {
        String style = VantaClickGuiScreen.getMode("Crosshair", "Style", "Custom");
        float sz = (float) Math.max(1.0, Math.min(4.0, VantaClickGuiScreen.getSlider("Crosshair", "Size", 1.5)));
        float gap = (float) Math.max(1.0, Math.min(8.0, VantaClickGuiScreen.getSlider("Crosshair", "Gap", 3.0)));
        int th = Math.max(1, (int) Math.round(VantaClickGuiScreen.getSlider("Crosshair", "Thickness", 1.2)));
        boolean dyn = VantaClickGuiScreen.getBool("Crosshair", "Dynamic", true);
        float targetGap = gap + (dyn ? (float) Math.min(4.5, client.player.getVelocity().horizontalLength() * 12.0) : 0f);
        smoothCrosshairGap = lerp(smoothCrosshairGap, targetGap, 0.22f);
        gap = smoothCrosshairGap;

        int cx = sw / 2, cy = sh / 2;
        if ("Circle".equals(style)) {
            float rad = 2.5f + sz * 2.2f;
            float stroke = Math.max(1.0f, th * 0.9f);
            int segs = 36;
            for (int i = 0; i < segs; i++) {
                double a1 = (i / (double) segs) * Math.PI * 2.0;
                double a2 = ((i + 1) / (double) segs) * Math.PI * 2.0;
                float x1 = cx + (float) (Math.cos(a1) * rad);
                float y1 = cy + (float) (Math.sin(a1) * rad);
                float x2 = cx + (float) (Math.cos(a2) * rad);
                float y2 = cy + (float) (Math.sin(a2) * rad);
                VantaRender.drawLine(ctx, x1, y1, x2, y2, stroke + 1.4f, 0xAA000000);
                VantaRender.drawLine(ctx, x1, y1, x2, y2, stroke, accent);
            }
            return;
        }
        if ("Dot".equals(style)) {
            float r = 1.6f + sz * 0.8f;
            VantaRender.drawGlow(ctx, cx, cy, r + 3.5f, withAlpha(accent, 110));
            VantaRender.drawCircle(ctx, cx, cy, r, particleCore());
            return;
        }
        if ("Custom".equals(style)) {
            int drawSize = Math.max(10, Math.round(9f * (1.25f + sz * 0.75f)));
            VantaRender.drawCustomCrosshair(ctx, VantaClickGuiScreen.getCustomCrosshair(), cx, cy, drawSize, accent);
            return;
        }
        // Cross (гладкие скруглённые линии вместо пиксельных прямоугольников)
        int len = Math.max(3, Math.round(sz * 3.8f));
        int g = Math.round(gap);
        int armW = Math.max(1, th);
        int rad = Math.max(1, armW / 2);
        int ht = armW / 2;
        VantaRender.drawRoundedRect(ctx, cx - g - len - 1, cy - ht - 1, len + 2, armW + 2, rad + 1, 0x99000000);
        VantaRender.drawRoundedRect(ctx, cx + g - 1, cy - ht - 1, len + 2, armW + 2, rad + 1, 0x99000000);
        VantaRender.drawRoundedRect(ctx, cx - ht - 1, cy - g - len - 1, armW + 2, len + 2, rad + 1, 0x99000000);
        VantaRender.drawRoundedRect(ctx, cx - ht - 1, cy + g - 1, armW + 2, len + 2, rad + 1, 0x99000000);

        VantaRender.drawRoundedRect(ctx, cx - g - len, cy - ht, len, armW, rad, accent);
        VantaRender.drawRoundedRect(ctx, cx + g, cy - ht, len, armW, rad, accent);
        VantaRender.drawRoundedRect(ctx, cx - ht, cy - g - len, armW, len, rad, accent);
        VantaRender.drawRoundedRect(ctx, cx - ht, cy + g, armW, len, rad, accent);
    }

    private static void drawTargetAvatar(DrawContext ctx, LivingEntity target, int x, int y, int size, int hpColor, int a) {
        if (target instanceof AbstractClientPlayerEntity pl) {
            VantaRender.drawRoundedRect(ctx, x - 2, y - 2, size + 4, size + 4, 6, scaleAlpha(withAlpha(hpColor, 95), a));
            PlayerSkinDrawer.draw(ctx, pl.getSkin(), x, y, size);
            VantaRender.drawRoundedOutline(ctx, x - 1, y - 1, size + 2, size + 2, 5, scaleAlpha(withAlpha(hpColor, 200), a));
        } else {
            float rad = size * 0.5f;
            float cx = x + rad, cy = y + rad;
            VantaRender.drawGlow(ctx, cx, cy, rad + 3f, scaleAlpha(withAlpha(hpColor, 95), a));
            VantaRender.drawCircle(ctx, cx, cy, rad, scaleAlpha(withAlpha(hpColor, 68), a));
            VantaRender.drawRing(ctx, cx, cy, rad, scaleAlpha(withAlpha(hpColor, 230), a));
            String init = target.getName().getString().isEmpty() ? "?" : target.getName().getString().substring(0, 1).toUpperCase(Locale.ROOT);
            VantaRender.drawCenteredText(ctx, init, cx, cy - 6.2f, 10.0f, true, scaleAlpha(textMain(), a));
        }
    }

    private static void renderTargetHud(DrawContext ctx, MinecraftClient client, int sw, int sh,
                                        int accent, long now, float dt, boolean edit) {
        boolean hasLinger = lastTarget != null && lastTarget.isAlive() && (now - lastTargetMs) < 2800L;
        boolean show = hasLinger || edit;
        targetAlphaAnim = lerp(targetAlphaAnim, show ? 1f : 0f, Math.min(1f, dt * 13f));
        if (targetAlphaAnim < 0.03f) return;

        LivingEntity target = hasLinger ? lastTarget : client.player;
        String name = target.getName().getString();
        float hp = target.getHealth(), maxHp = Math.max(1f, target.getMaxHealth());
        float pct = MathHelper.clamp(hp / maxHp, 0f, 1f);
        targetHpSmooth = lerp(targetHpSmooth, pct, Math.min(1f, dt * 12f));
        targetTrailSmooth = targetTrailSmooth < targetHpSmooth ? targetHpSmooth : lerp(targetTrailSmooth, targetHpSmooth, Math.min(1f, dt * 3.0f));

        String style = VantaClickGuiScreen.getMode("Target HUD", "Style", "Card");
        boolean showDist = VantaClickGuiScreen.getBool("Target HUD", "Distance", true);
        boolean showPct = VantaClickGuiScreen.getBool("Target HUD", "Percent", true);
        int hpColor = pct > 0.55f ? accent : (pct > 0.28f ? 0xFFF5B749 : 0xFFFF4F72);
        boolean hurt = target.hurtTime > 0;
        int a = Math.round(targetAlphaAnim * 255f);

        if ("Compact".equals(style)) {
            int w = 152, h = 30;
            int[] pos = resolvePos("target", (sw - w) / 2, 38, w, h, sw, sh);
            pushScale(ctx, pos[0], pos[1], "target");
            VantaRender.drawRoundedRect(ctx, -1, 2, w + 2, h, 9, scaleAlpha(0x40000000, a));
            VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 8, scaleAlpha(hurt ? blendColors(cardBg(), 0xEE4A1426, 0.35f) : cardBg(), a));
            VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 8, scaleAlpha(hurt ? 0xAAFF5C7C : cardBorder(), a));
            drawTargetAvatar(ctx, target, 6, 5, 20, hpColor, a);
            VantaRender.drawText(ctx, name, 32, 4.8f, 7.6f, true, scaleAlpha(textMain(), a));
            String hpShort = String.format(Locale.US, "%.0f", hp);
            VantaRender.drawText(ctx, hpShort, w - VantaRender.getTextWidth(hpShort, 7.2f, true) - 8, 5.2f, 7.2f, true, scaleAlpha(hpColor, a));
            int bx = 32, by = 19, bw = w - 40;
            VantaRender.drawRoundedRect(ctx, bx, by, bw, 5, 2, scaleAlpha(trackBg(), a));
            int tw = Math.max(0, Math.round(bw * targetTrailSmooth));
            if (tw >= 4) VantaRender.drawRoundedRect(ctx, bx, by, tw, 5, 2, scaleAlpha(0xCCFFE0EC, a));
            int fw = Math.max(0, Math.round(bw * targetHpSmooth));
            if (fw >= 4) VantaRender.drawRoundedRect(ctx, bx, by, fw, 5, 2, scaleAlpha(hpColor, a));
            popScale(ctx);
            return;
        }

        if ("Minimal".equals(style)) {
            String hpTxt = String.format(Locale.US, "%.1f HP", hp);
            int w = Math.max(118, Math.round(VantaRender.getTextWidth(name, 7.8f, true) + VantaRender.getTextWidth(hpTxt, 6.8f, true) + 46));
            int h = 28;
            int[] pos = resolvePos("target", (sw - w) / 2, 38, w, h, sw, sh);
            pushScale(ctx, pos[0], pos[1], "target");
            VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 14, scaleAlpha(cardBg(), a));
            VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 14, scaleAlpha(hurt ? 0xAAFF5C7C : cardBorder(), a));
            drawTargetAvatar(ctx, target, 5, 5, 18, hpColor, a);
            VantaRender.drawText(ctx, name, 28, 7.5f, 7.8f, true, scaleAlpha(textMain(), a));
            VantaRender.drawText(ctx, hpTxt, w - VantaRender.getTextWidth(hpTxt, 6.8f, true) - 10, 8.3f, 6.8f, true, scaleAlpha(hpColor, a));
            popScale(ctx);
            return;
        }

        // Card (default)
        int w = 166, h = 48;
        int[] pos = resolvePos("target", (sw - w) / 2, 38, w, h, sw, sh);
        pushScale(ctx, pos[0], pos[1], "target");
        VantaRender.drawRoundedRect(ctx, -2, 3, w + 4, h + 1, 12, scaleAlpha(0x45000000, a));
        VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 11, scaleAlpha(hurt ? blendColors(cardBg(), 0xEE4A1426, 0.35f) : cardBg(), a));
        VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 11, scaleAlpha(hurt ? 0xAAFF5C7C : cardBorder(), a));

        drawTargetAvatar(ctx, target, 10, 10, 28, hpColor, a);

        VantaRender.drawText(ctx, name, 44, 7.0f, 8.3f, true, scaleAlpha(textMain(), a));
        if (showDist) {
            String distText = String.format(Locale.US, "%.1fm", target == client.player ? 0.0 : client.player.distanceTo(target));
            VantaRender.drawText(ctx, distText, w - VantaRender.getTextWidth(distText, 6.4f, true) - 9, 8.2f, 6.4f, true, scaleAlpha(textMuted(), a));
        }

        VantaRender.drawText(ctx, String.format(Locale.US, "%.1f HP", hp), 44, 19.5f, 6.9f, true, scaleAlpha(hpColor, a));
        if (showPct) {
            String pctText = Math.round(pct * 100f) + "%";
            VantaRender.drawText(ctx, pctText, w - VantaRender.getTextWidth(pctText, 6.4f, true) - 9, 19.8f, 6.4f, true, scaleAlpha(textMuted(), a));
        }

        int barX = 44, barY = 33, barW = w - 53;
        VantaRender.drawRoundedRect(ctx, barX, barY, barW, 6, 3, scaleAlpha(trackBg(), a));
        int trailW = Math.max(0, Math.round(barW * targetTrailSmooth));
        if (trailW >= 5) VantaRender.drawRoundedRect(ctx, barX, barY, trailW, 6, 3, scaleAlpha(0xCCFFE0EC, a));
        int fillW = Math.max(0, Math.round(barW * targetHpSmooth));
        if (fillW >= 5) VantaRender.drawRoundedRect(ctx, barX, barY, fillW, 6, 3, scaleAlpha(hpColor, a));

        for (int i = TARGET_HUD_SPARKS.size() - 1; i >= 0; i--) {
            HudSpark hs = TARGET_HUD_SPARKS.get(i);
            long age = now - hs.bornMs;
            if (age > hs.lifeMs) { TARGET_HUD_SPARKS.remove(i); continue; }
            hs.x += hs.vx * dt;
            hs.y += hs.vy * dt;
            hs.vx *= Math.pow(0.18, dt);
            hs.vy *= Math.pow(0.18, dt);
            float life = 1f - age / (float) hs.lifeMs;
            VantaRender.drawGlow(ctx, hs.x, hs.y, hs.size * 1.9f, scaleAlpha(withAlpha(hs.color, Math.round(life * 165f)), a));
            VantaRender.drawShape(ctx, hs.shape, hs.x, hs.y, hs.size * (0.5f + 0.5f * life), scaleAlpha(withAlpha(particleCore(), Math.round(life * 245f)), a));
        }
        popScale(ctx);
    }

    private static void renderTotemBar(DrawContext ctx, MinecraftClient client, int sw, int sh, int accent) {
        int count = 0;
        for (int i = 0; i < client.player.getInventory().size(); i++) {
            ItemStack st = client.player.getInventory().getStack(i);
            if (st.isOf(Items.TOTEM_OF_UNDYING)) count += st.getCount();
        }
        int w = 44, h = 20;
        int[] pos = resolvePos("totem", sw / 2 + 100, sh - 24, w, h, sw, sh);
        pushScale(ctx, pos[0], pos[1], "totem");
        int borderC = count > 0 ? withAlpha(accent, 110) : 0xCCFF4D6D;
        VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 7, borderC);
        VantaRender.drawRoundedRect(ctx, 1, 1, w - 2, h - 2, 6, cardBg());
        ctx.drawItem(new ItemStack(Items.TOTEM_OF_UNDYING), 2, 2);
        VantaRender.drawText(ctx, String.valueOf(count), 22, 4.5f, 8.2f, true, count > 0 ? textMain() : 0xFFFF5C7C);
        popScale(ctx);
    }

    private static void renderArmor(DrawContext ctx, MinecraftClient client, int sw, int sh, boolean edit) {
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        int w = 96, h = 24;
        int[] pos = resolvePos("armor", sw / 2 - 48, sh - 59, w, h, sw, sh);
        pushScale(ctx, pos[0], pos[1], "armor");
        int drawn = 0;
        for (EquipmentSlot slot : slots) {
            ItemStack stack = client.player.getEquippedStack(slot);
            if (!stack.isEmpty()) {
                int x = drawn * 24;
                VantaRender.drawRoundedRect(ctx, x, 0, 21, 21, 6, cardBg());
                VantaRender.drawRoundedOutline(ctx, x, 0, 21, 21, 6, cardBorder());
                ctx.drawItem(stack, x + 2, 2);
                if (stack.isDamageable()) {
                    int pct = Math.max(0, Math.round((1f - (float) stack.getDamage() / stack.getMaxDamage()) * 100f));
                    int col = pct > 50 ? 0xFF39C98A : (pct > 25 ? 0xFFE5A93B : 0xFFFF5274);
                    VantaRender.drawCenteredText(ctx, pct + "%", x + 10.5f, -9, 5.8f, true, col);
                }
                drawn++;
            }
        }
        if (drawn == 0 && edit) {
            VantaRender.drawRoundedRect(ctx, 0, 0, w, 21, 6, cardBg());
            VantaRender.drawRoundedOutline(ctx, 0, 0, w, 21, 6, cardBorder());
            VantaRender.drawCenteredText(ctx, "Armor HUD", w * 0.5f, 6, 6.8f, true, textMuted());
        }
        popScale(ctx);
    }

    private static void renderCoords(DrawContext ctx, MinecraftClient client, int sw, int sh) {
        int px = MathHelper.floor(client.player.getX()), py = MathHelper.floor(client.player.getY()), pz = MathHelper.floor(client.player.getZ());
        double dx = client.player.getX() - client.player.lastRenderX, dz = client.player.getZ() - client.player.lastRenderZ;
        String line = String.format(Locale.US, "%d %d %d  •  %.1f BPS", px, py, pz, Math.sqrt(dx * dx + dz * dz) * 20.0);
        int w = Math.round(VantaRender.getTextWidth(line, 7.2f, true) + 16), h = 19;
        int[] pos = resolvePos("coords", 10, sh - 28, w, h, sw, sh);
        pushScale(ctx, pos[0], pos[1], "coords");
        VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 7, cardBg());
        VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 7, cardBorder());
        VantaRender.drawText(ctx, line, 8, 4f, 7.2f, true, textMain());
        popScale(ctx);
    }

    private static void renderKeyStrokes(DrawContext ctx, MinecraftClient client, int sw, int sh, int accent) {
        int ks = 21, gap = 3, fw = ks * 3 + gap * 2, fh = (ks + gap) * 2 + 34;
        int[] pos = resolvePos("keystrokes", 10, sh - 118, fw, fh, sw, sh);
        long h = client.getWindow().getHandle();
        pushScale(ctx, pos[0], pos[1], "keystrokes");
        drawKey(ctx, "W", ks + gap, 0, ks, ks, GLFW.glfwGetKey(h, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS, accent);
        drawKey(ctx, "A", 0, ks + gap, ks, ks, GLFW.glfwGetKey(h, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS, accent);
        drawKey(ctx, "S", ks + gap, ks + gap, ks, ks, GLFW.glfwGetKey(h, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS, accent);
        drawKey(ctx, "D", (ks + gap) * 2, ks + gap, ks, ks, GLFW.glfwGetKey(h, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS, accent);
        int hw = (fw - gap) / 2;
        drawKey(ctx, "LMB", 0, (ks + gap) * 2, hw, 16, GLFW.glfwGetMouseButton(h, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS, accent);
        drawKey(ctx, "RMB", hw + gap, (ks + gap) * 2, hw, 16, GLFW.glfwGetMouseButton(h, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS, accent);
        drawKey(ctx, "SPACE", 0, (ks + gap) * 2 + 19, fw, 15, GLFW.glfwGetKey(h, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS, accent);
        popScale(ctx);
    }

    private static void drawKey(DrawContext ctx, String lbl, int x, int y, int w, int h, boolean down, int accent) {
        VantaRender.drawRoundedRect(ctx, x, y, w, h, 5, down ? withAlpha(accent, 210) : cardBg());
        VantaRender.drawRoundedOutline(ctx, x, y, w, h, 5, down ? withAlpha(0xFFFFFFFF, 145) : cardBorder());
        VantaRender.drawCenteredText(ctx, lbl, x + w * 0.5f, y + (h - 9) * 0.5f, 6.8f, true, down ? 0xFFFFFFFF : textMain());
    }

    private static void renderInventory(DrawContext ctx, MinecraftClient client, int sw, int sh) {
        int w = 156, h = 54;
        int[] pos = resolvePos("inventory", sw - 166, sh - 64, w, h, sw, sh);
        pushScale(ctx, pos[0], pos[1], "inventory");
        VantaRender.drawRoundedRect(ctx, 0, 0, w, h, 8, cardBg());
        VantaRender.drawRoundedOutline(ctx, 0, 0, w, h, 8, cardBorder());
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                ItemStack st = client.player.getInventory().getStack(9 + row * 9 + col);
                if (!st.isEmpty()) ctx.drawItem(st, 3 + col * 17, 2 + row * 17);
            }
        }
        popScale(ctx);
    }

    private static void renderArrayList(DrawContext ctx, int sw, int sh, int accent, long now, boolean edit) {
        boolean lower = VantaClickGuiScreen.getBool("ArrayList", "Lowercase", false);
        List<String> list = new ArrayList<>();
        for (VantaClickGuiScreen.Module m : VantaClickGuiScreen.getAllModules()) {
            if (m.enabled) list.add(lower ? m.name.toLowerCase(Locale.ROOT) : m.name);
        }
        if (list.isEmpty() && !edit) return;
        list.sort(Comparator.comparingDouble((String s) -> VantaRender.getTextWidth(s, 7.5f, true)).reversed());

        int maxW = 64;
        for (String s : list) maxW = Math.max(maxW, Math.round(VantaRender.getTextWidth(s, 7.5f, true) + 18));
        int[] pos = resolvePos("arraylist", sw - maxW - 10, 10, maxW, Math.max(18, list.size() * 17), sw, sh);
        int accent2 = shiftHue(accent, 0.16f);

        pushScale(ctx, pos[0], pos[1], "arraylist");
        int y = 0;
        for (int i = 0; i < list.size(); i++) {
            String s = list.get(i);
            int w = Math.round(VantaRender.getTextWidth(s, 7.5f, true) + 16);
            int x = maxW - w;
            float wave = 0.5f + 0.5f * (float) Math.sin(now * 0.0032 - i * 0.55f);
            int col = lerpColor(accent, accent2, wave);
            VantaRender.drawRoundedRect(ctx, x, y, w, 15, 5, withAlpha(cardBg(), 220));
            VantaRender.drawRoundedOutline(ctx, x, y, w, 15, 5, withAlpha(cardBorder(), 145));
            VantaRender.drawRoundedRect(ctx, x + w - 3, y + 2, 2, 11, 1, col);
            VantaRender.drawText(ctx, s, x + 6, y + 2.4f, 7.5f, true, lerpColor(textMain(), col, 0.30f));
            y += 17;
        }
        popScale(ctx);
    }

    private static void renderToasts(DrawContext ctx, int sw, int sh, int accent, long now) {
        TOASTS.removeIf(t -> now - t.createdMs > 2400L);
        int y = sh - 34;
        for (int i = TOASTS.size() - 1; i >= 0; i--) {
            Toast t = TOASTS.get(i);
            float age = (now - t.createdMs) / 1000f;
            float inOut = Math.max(0f, Math.min(1f, age < 0.22f ? (age / 0.22f) : (age > 2.0f ? (2.4f - age) / 0.4f : 1f)));
            float ease = 1f - (float) Math.pow(1f - inOut, 3);
            int a = Math.round(ease * 255f);
            String sub = t.enabled ? "Включено" : "Выключено";
            int stateCol = t.enabled ? accent : 0xFFFF5C7C;
            int w = Math.max(116, Math.round(Math.max(VantaRender.getTextWidth(t.title, 7.6f, true), VantaRender.getTextWidth(sub, 6.2f, false)) + 32));
            int h = 28, x = sw - w - 12 + Math.round((1f - ease) * (w + 18));

            VantaRender.drawRoundedRect(ctx, x - 1, y + 2, w + 2, h, 8, scaleAlpha(0x40000000, a));
            VantaRender.drawRoundedRect(ctx, x, y, w, h, 8, scaleAlpha(cardBg(), a));
            VantaRender.drawRoundedOutline(ctx, x, y, w, h, 8, scaleAlpha(cardBorder(), a));
            VantaRender.drawGlow(ctx, x + 13, y + 13, 7f, scaleAlpha(withAlpha(stateCol, 115), a));
            VantaRender.drawCircle(ctx, x + 13, y + 13, 3.2f, scaleAlpha(stateCol, a));
            VantaRender.drawText(ctx, t.title, x + 23, y + 4.5f, 7.6f, true, scaleAlpha(textMain(), a));
            VantaRender.drawText(ctx, sub, x + 23, y + 14.5f, 6.2f, false, scaleAlpha(stateCol, a));
            int pw = Math.round((w - 16) * Math.max(0f, 1f - age / 2.4f));
            if (pw >= 2) VantaRender.drawRoundedRect(ctx, x + 8, y + h - 3, pw, 2, 1, scaleAlpha(stateCol, a));
            y -= (h + 6);
        }
    }

    // ===================== УТИЛИТЫ ЦВЕТА =====================
    private static int withAlpha(int rgb, int a) { return (Math.max(0, Math.min(255, a)) << 24) | (rgb & 0x00FFFFFF); }
    private static int scaleAlpha(int argb, int screenAlpha) { return ((((argb >>> 24) & 0xFF) * screenAlpha / 255) << 24) | (argb & 0x00FFFFFF); }
    private static int blendColors(int c1, int c2, float t) { return lerpColor(c1, c2, t); }

    private static int lerpColor(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
        return (Math.round(a1 + (a2 - a1) * t) << 24) | (Math.round(r1 + (r2 - r1) * t) << 16)
                | (Math.round(g1 + (g2 - g1) * t) << 8) | Math.round(b1 + (b2 - b1) * t);
    }

    private static int shiftHue(int argb, float shift) {
        float[] hsb = java.awt.Color.RGBtoHSB((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, null);
        return (argb & 0xFF000000) | (java.awt.Color.HSBtoRGB((hsb[0] + shift) % 1f, Math.min(1f, hsb[1] * 0.95f), hsb[2]) & 0x00FFFFFF);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    private record Toast(String title, boolean enabled, long createdMs) {}
    private record TrailNode(double x, double y, double z, long createdMs) {}
    private record JumpCircle(double x, double y, double z, long bornMs) {}
    private record HitBubble(double x, double y, double z, int color, long bornMs) {}

    private static final class HudSpark {
        float x, y, vx, vy;
        final float size;
        final String shape;
        final int color;
        final long bornMs, lifeMs;
        HudSpark(float x, float y, float vx, float vy, float size, String shape, int color, long bornMs, long lifeMs) {
            this.x = x; this.y = y; this.vx = vx; this.vy = vy;
            this.size = size; this.shape = shape; this.color = color; this.bornMs = bornMs; this.lifeMs = lifeMs;
        }
    }

    private static final class WorldOrb {
        double x, y, z, vx, vy, vz;
        final float size, phase;
        final String shape;
        final long bornMs, lifeMs;
        WorldOrb(double x, double y, double z, double vx, double vy, double vz,
                 float size, float phase, String shape, long bornMs, long lifeMs) {
            this.x = x; this.y = y; this.z = z; this.vx = vx; this.vy = vy; this.vz = vz;
            this.size = size; this.phase = phase; this.shape = shape; this.bornMs = bornMs; this.lifeMs = lifeMs;
        }
        double distSq(double px, double py, double pz) {
            double dx = x - px, dy = y - py, dz = z - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private static final class DamageText {
        double x, y, z, vx, vy, vz;
        final String text;
        final boolean crit, heal;
        final long bornMs;
        DamageText(double x, double y, double z, double vx, double vy, double vz, String text, boolean crit, boolean heal, long bornMs) {
            this.x = x; this.y = y; this.z = z; this.vx = vx; this.vy = vy; this.vz = vz;
            this.text = text; this.crit = crit; this.heal = heal; this.bornMs = bornMs;
        }
    }
    private record KillFx(double x, double y, double z, double w, double h, String style, long bornMs) {}

    private static final class HitSpark {
        double x, y, z, vx, vy, vz;
        final float size;
        final String shape;
        final int customColor;
        final long bornMs, lifeMs;
        HitSpark(double x, double y, double z, double vx, double vy, double vz,
                 float size, String shape, int customColor, long bornMs, long lifeMs) {
            this.x = x; this.y = y; this.z = z; this.vx = vx; this.vy = vy; this.vz = vz;
            this.size = size; this.shape = shape; this.customColor = customColor; this.bornMs = bornMs; this.lifeMs = lifeMs;
        }
    }
}
