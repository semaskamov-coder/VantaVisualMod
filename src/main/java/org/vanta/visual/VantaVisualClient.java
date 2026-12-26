package org.vanta.visual;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWScrollCallback;

import java.util.HashMap;
import java.util.Map;

public class VantaVisualClient implements ClientModInitializer {
    private static boolean rightShiftWasDown = false;
    private static long lastToggleMs = 0L;
    private static final long TOGGLE_COOLDOWN_MS = 220L;

    private static int lastHitTargetId = -1;
    private static LivingEntity lastHitEntity = null;
    private static double lastHitX = 0, lastHitY = 0, lastHitZ = 0;
    private static double lastHitW = 0.6, lastHitH = 1.8;
    private static int lastHitHurtTime = 0;
    private static long lastHitBurstMs = 0L;
    private static int lastTotemCount = -1;
    private static boolean wasOnGround = true;

    private static final Map<String, Boolean> BIND_WAS_DOWN = new HashMap<>();
    private static boolean scrollHooked = false;
    private static GLFWScrollCallback prevScrollCallback = null;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        HudElementRegistry.addLast(Identifier.of("vantavisual", "hud"), (ctx, tc) -> VantaHud.render(ctx));
    }

    private static void ensureScrollHook(long handle) {
        if (scrollHooked || handle == 0L) return;
        scrollHooked = true;
        prevScrollCallback = GLFW.glfwSetScrollCallback(handle, (win, xoff, yoff) -> {
            if (VantaHud.handleChatScroll(yoff)) return;
            if (prevScrollCallback != null) prevScrollCallback.invoke(win, xoff, yoff);
        });
    }

    private void onClientTick(MinecraftClient client) {
        if (client == null || client.getWindow() == null) {
            rightShiftWasDown = false;
            return;
        }

        long handle = client.getWindow().getHandle();
        ensureScrollHook(handle);

        boolean isDown = GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        long now = System.currentTimeMillis();

        // Right Shift rising-edge + cooldown
        if (isDown && !rightShiftWasDown && (now - lastToggleMs) >= TOGGLE_COOLDOWN_MS) {
            if (client.player != null && client.world != null) {
                if (client.currentScreen == null) {
                    lastToggleMs = now;
                    client.setScreen(new VantaClickGuiScreen());
                } else if (client.currentScreen instanceof VantaClickGuiScreen gui) {
                    lastToggleMs = now;
                    gui.close();
                }
            }
        }
        rightShiftWasDown = isDown;

        if (client.player == null || client.world == null) {
            VantaHud.clearEffects();
            lastTotemCount = -1;
            wasOnGround = true;
            return;
        }

        // 0. Проверка биндов модулей (только когда не открыт экран)
        if (client.currentScreen == null) {
            for (VantaClickGuiScreen.Module m : VantaClickGuiScreen.getAllModules()) {
                if (m.bindKey == 0) continue;
                boolean down = GLFW.glfwGetKey(handle, m.bindKey) == GLFW.GLFW_PRESS;
                boolean was = Boolean.TRUE.equals(BIND_WAS_DOWN.get(m.name));
                if (down && !was) {
                    m.enabled = !m.enabled;
                    VantaHud.pushToast(m.name, m.enabled);
                    VantaClickGuiScreen.saveActiveConfigQuiet();
                }
                BIND_WAS_DOWN.put(m.name, down);
            }
        } else {
            BIND_WAS_DOWN.clear();
        }

        // 1. Auto Sprint (надёжный триггер по клавише вперёд)
        if (VantaClickGuiScreen.isEnabled("Auto Sprint")) {
            boolean movingFwd = client.options.forwardKey.isPressed() || client.player.forwardSpeed > 0.01f;
            if (movingFwd && !client.player.isSneaking() && !client.player.horizontalCollision
                    && !client.player.isUsingItem() && client.player.getHungerManager().getFoodLevel() > 6) {
                client.player.setSprinting(true);
                client.options.sprintKey.setPressed(true);
            }
        }

        // 2. Jump Circles
        boolean onGround = client.player.isOnGround();
        if (VantaClickGuiScreen.isEnabled("Jump Circles")
                && wasOnGround && !onGround && client.player.getVelocity().y > 0.12) {
            VantaHud.spawnJumpCircle(client.player.getX(), client.player.getY(), client.player.getZ());
        }
        wasOnGround = onGround;

        // 3. Trails
        if (VantaClickGuiScreen.isEnabled("Trails")) {
            double dx = client.player.getX() - client.player.lastRenderX;
            double dy = client.player.getY() - client.player.lastRenderY;
            double dz = client.player.getZ() - client.player.lastRenderZ;
            if (dx * dx + dy * dy + dz * dz > 0.0002) {
                VantaHud.addTrailPoint(client.player.getX(), client.player.getY(), client.player.getZ());
            }
        }

        // 4. Hit Particles + Damage Particles + Kill Effect + Custom Hit Sound
        if (lastHitEntity != null) {
            if (!lastHitEntity.isAlive() || lastHitEntity.isRemoved() || lastHitEntity.getHealth() <= 0f) {
                if (VantaClickGuiScreen.isEnabled("Kill Effect")) {
                    VantaHud.spawnKillEffect(lastHitX, lastHitY, lastHitZ, lastHitW, lastHitH);
                }
                if (VantaClickGuiScreen.isEnabled("Kill Sound")) {
                    String killSound = VantaClickGuiScreen.getMode("Kill Sound", "Sound", "Crystal");
                    float killVolume = (float) VantaClickGuiScreen.getSlider("Kill Sound", "Volume", 0.50);
                    VantaSounds.playHitSound(killSound, killVolume, false);
                }
                lastHitEntity = null;
                lastHitTargetId = -1;
                lastHitHurtTime = 0;
            } else {
                lastHitX = lastHitEntity.getX();
                lastHitY = lastHitEntity.getY();
                lastHitZ = lastHitEntity.getZ();
                lastHitW = lastHitEntity.getWidth();
                lastHitH = lastHitEntity.getHeight();
            }
        }

        if (client.targetedEntity instanceof LivingEntity target && target.isAlive()) {
            VantaHud.setLastTarget(target);
            int id = target.getId();
            int ht = target.hurtTime;
            if (id != lastHitTargetId) {
                lastHitTargetId = id;
                lastHitEntity = target;
                lastHitX = target.getX();
                lastHitY = target.getY();
                lastHitZ = target.getZ();
                lastHitW = target.getWidth();
                lastHitH = target.getHeight();
                lastHitHurtTime = ht;
            } else {
                if (ht > lastHitHurtTime && ht >= 6 && (now - lastHitBurstMs) >= 100L) {
                    boolean isCrit = client.player.fallDistance > 0.0f && !client.player.isOnGround();
                    double hx = target.getX();
                    double hy = target.getY() + target.getHeight() * 0.56;
                    double hz = target.getZ();

                    VantaHud.spawnTargetHudBurst(isCrit);

                    if (VantaClickGuiScreen.isEnabled("Damage Particles")) {
                        float dmg = isCrit ? 6.0f : 3.5f;
                        VantaHud.spawnDamageNumber(hx, target.getY() + target.getHeight() + 0.15, hz, -dmg, isCrit);
                    }
                    String particleWhere = VantaClickGuiScreen.getMode("Particles", "Where", "Both");
                    boolean legacyHitParticles = VantaClickGuiScreen.isEnabled("Particles")
                            && ("Both".equals(particleWhere) || "Hit".equals(particleWhere));
                    if (VantaClickGuiScreen.isEnabled("Hit Particles") || legacyHitParticles) {
                        int count = VantaClickGuiScreen.isEnabled("Hit Particles")
                                ? (int) Math.max(6, Math.min(64, Math.round(VantaClickGuiScreen.getSlider("Hit Particles", "Amount", 26.0))))
                                : (int) Math.max(10, Math.min(40, Math.round(VantaClickGuiScreen.getSlider("Particles", "Amount", 32.0) * 0.75)));
                        VantaHud.spawnHitBurst(hx, hy, hz, count, isCrit ? 0xFFFFD866 : VantaClickGuiScreen.getAccentColor());
                    }
                    if (VantaClickGuiScreen.isEnabled("Hit Bubbles") || VantaClickGuiScreen.isEnabled("Hit Waves")) {
                        VantaHud.spawnHitBubble(hx, hy, hz, VantaClickGuiScreen.getAccentColor());
                    }
                    if (VantaClickGuiScreen.isEnabled("Hit Sound")) {
                        boolean critOnly = VantaClickGuiScreen.getBool("Hit Sound", "Crit Only", false);
                        if (!critOnly || isCrit) {
                            float vol = (float) VantaClickGuiScreen.getSlider("Hit Sound", "Volume", 0.65);
                            String soundMode = VantaClickGuiScreen.getMode("Hit Sound", "Sound", "Velvet");
                            VantaSounds.playHitSound(soundMode, vol, isCrit);
                        }
                    }
                    lastHitBurstMs = now;
                }
                lastHitHurtTime = ht;
            }
        }

        // 5. Totem Pop Burst
        if (VantaClickGuiScreen.isEnabled("Totem Pop")) {
            int curTotems = 0;
            for (int i = 0; i < client.player.getInventory().size(); i++) {
                ItemStack st = client.player.getInventory().getStack(i);
                if (st.isOf(Items.TOTEM_OF_UNDYING)) curTotems += st.getCount();
            }
            if (lastTotemCount >= 0 && curTotems < lastTotemCount) {
                VantaHud.triggerTotemPop(client.player.getX(), client.player.getY() + 1.0, client.player.getZ());
            }
            lastTotemCount = curTotems;
        } else {
            lastTotemCount = -1;
        }
    }

    public static void notifyGuiClosed() {
        rightShiftWasDown = true;
        lastToggleMs = System.currentTimeMillis();
    }
}
