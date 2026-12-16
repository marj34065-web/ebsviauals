package dev.soupvisuals;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public class SoupVisualsClient implements ClientModInitializer {
    public static final String MOD_ID = "soupvisuals";

    @Override
    public void onInitializeClient() {
        Manager.init();

        // Открыть меню: Right Shift или команда /sv (удобно на планшете)
        KeyBinding open = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.soupvisuals.open", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT, KeyBinding.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (open.wasPressed()) mc.setScreen(new ClickGui());
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("sv").executes(ctx -> {
                    MinecraftClient mc = ctx.getSource().getClient();
                    mc.send(() -> mc.setScreen(new ClickGui()));
                    return 1;
                })));

        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                Identifier.of(MOD_ID, "hud"),
                (context, tickCounter) -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc.player == null || mc.options.hudHidden) return;
                    for (Feature f : Manager.all()) {
                        if (f.isEnabled()) f.onHud(context, mc);
                    }
                });
    }

    // ===================== Модули =====================

    public abstract static class Feature {
        public final String name;
        public final String description;
        public final String category;
        private boolean enabled;

        protected Feature(String name, String description, String category, boolean enabledByDefault) {
            this.name = name;
            this.description = description;
            this.category = category;
            this.enabled = enabledByDefault;
        }

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; Manager.save(); }
        public void toggle() { setEnabled(!enabled); }
        public void onHud(DrawContext ctx, MinecraftClient mc) {}
    }

    public static final class Manager {
        private static final List<Feature> LIST = new ArrayList<>();
        private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("soupvisuals.properties");

        private Manager() {}

        static void init() {
            LIST.add(new Watermark());
            LIST.add(new SoupCounter());
            LIST.add(new HpBar());
            load();
        }

        public static List<Feature> all() { return LIST; }

        public static void save() {
            Properties p = new Properties();
            for (Feature f : LIST) p.setProperty(f.name, String.valueOf(f.enabled));
            try (Writer w = Files.newBufferedWriter(CONFIG)) {
                p.store(w, "SoupVisuals");
            } catch (IOException ignored) {}
        }

        private static void load() {
            if (!Files.exists(CONFIG)) return;
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(CONFIG)) {
                p.load(r);
            } catch (IOException e) { return; }
            for (Feature f : LIST) {
                String v = p.getProperty(f.name);
                if (v != null) f.enabled = Boolean.parseBoolean(v);
            }
        }
    }

    public static class Watermark extends Feature {
        public Watermark() { super("Watermark", "Название и FPS", "Худ", true); }

        @Override
        public void onHud(DrawContext ctx, MinecraftClient mc) {
            String text = "SoupVisuals | " + mc.getCurrentFps() + " fps";
            int w = mc.textRenderer.getWidth(text) + 10;
            ctx.fill(4, 4, 4 + w, 18, 0xB0101014);
            ctx.fill(4, 4, 6, 18, 0xFF7C6CFF);
            ctx.drawTextWithShadow(mc.textRenderer, text, 10, 8, 0xFFFFFFFF);
        }
    }

    public static class SoupCounter extends Feature {
        public SoupCounter() { super("SoupCounter", "Сколько супов в инвентаре", "Худ", true); }

        @Override
        public void onHud(DrawContext ctx, MinecraftClient mc) {
            PlayerInventory inv = mc.player.getInventory();
            int soups = 0;
            for (int i = 0; i < inv.size(); i++) {
                ItemStack s = inv.getStack(i);
                if (s.isOf(Items.MUSHROOM_STEW)) soups += s.getCount();
            }
            String text = "Супы: " + soups;
            int color = soups == 0 ? 0xFFFF5555 : soups < 8 ? 0xFFFFAA00 : 0xFF55FF55;
            int w = mc.textRenderer.getWidth(text) + 10;
            ctx.fill(4, 22, 4 + w, 36, 0xB0101014);
            ctx.fill(4, 22, 6, 36, color);
            ctx.drawTextWithShadow(mc.textRenderer, text, 10, 26, color);
        }
    }

    public static class HpBar extends Feature {
        public HpBar() { super("HpBar", "Полоска здоровья", "Худ", true); }

        @Override
        public void onHud(DrawContext ctx, MinecraftClient mc) {
            float hp = mc.player.getHealth();
            float max = Math.max(1f, mc.player.getMaxHealth());
            float k = Math.min(1f, hp / max);
            int x = 4, y = 40, w = 90, h = 12;
            int color = k > 0.6f ? 0xFF2E9E2E : k > 0.3f ? 0xFFB57A00 : 0xFFB02A2A;
            ctx.fill(x, y, x + w, y + h, 0xB0101014);
            ctx.fill(x, y, x + (int) (w * k), y + h, color);
            String t = String.format("%.1f / %.0f", hp, max);
            ctx.drawTextWithShadow(mc.textRenderer, t, x + 4, y + 2, 0xFFFFFFFF);
        }
    }

    // ===================== ClickGUI =====================

    public static class ClickGui extends Screen {
        private static final String[] CATEGORIES = {"Визуалы", "Худ", "Утилиты"};
        private static final int PW = 340, PH = 190, SIDE = 90;
        private static int selected = 1;

        public ClickGui() { super(Text.literal("SoupVisuals")); }

        private int px() { return (width - PW) / 2; }
        private int py() { return (height - PH) / 2; }

        private List<Feature> current() {
            List<Feature> list = new ArrayList<>();
            for (Feature f : Manager.all()) if (f.category.equals(CATEGORIES[selected])) list.add(f);
            return list;
        }

        private int[] card(int i) {
            int col = i % 2, row = i / 2;
            return new int[]{px() + SIDE + 10 + col * 118, py() + 30 + row * 34, 112, 28};
        }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            int x = px(), y = py();
            ctx.fill(x, y, x + PW, y + PH, 0xEE14141A);
            ctx.fill(x, y, x + SIDE, y + PH, 0xEE0E0E12);
            ctx.drawTextWithShadow(textRenderer, "SoupVisuals", x + 10, y + 10, 0xFFFFFFFF);

            for (int i = 0; i < CATEGORIES.length; i++) {
                int cy = y + 34 + i * 20;
                boolean sel = i == selected;
                if (sel) {
                    ctx.fill(x + 4, cy - 3, x + SIDE - 4, cy + 13, 0xFF22222C);
                    ctx.fill(x + 4, cy - 3, x + 6, cy + 13, 0xFF7C6CFF);
                }
                ctx.drawTextWithShadow(textRenderer, CATEGORIES[i], x + 12, cy + 1, sel ? 0xFFFFFFFF : 0xFF8888A0);
            }

            ctx.drawTextWithShadow(textRenderer, CATEGORIES[selected], x + SIDE + 10, y + 12, 0xFFFFFFFF);

            List<Feature> mods = current();
            if (mods.isEmpty()) {
                ctx.drawTextWithShadow(textRenderer, "Пока пусто, скоро добавим", x + SIDE + 10, y + 36, 0xFF8888A0);
            }
            for (int i = 0; i < mods.size(); i++) {
                Feature m = mods.get(i);
                int[] c = card(i);
                ctx.fill(c[0], c[1], c[0] + c[2], c[1] + c[3], 0xFF1E1E26);
                ctx.drawTextWithShadow(textRenderer, m.name, c[0] + 6, c[1] + 5, 0xFFFFFFFF);
                String d = m.description;
                if (textRenderer.getWidth(d) > 70) d = textRenderer.trimToWidth(d, 66) + "...";
                ctx.drawTextWithShadow(textRenderer, d, c[0] + 6, c[1] + 16, 0xFF8888A0);
                int tx = c[0] + c[2] - 26, ty = c[1] + 7;
                ctx.fill(tx, ty, tx + 20, ty + 10, m.isEnabled() ? 0xFF7C6CFF : 0xFF3A3A46);
                int knob = m.isEnabled() ? tx + 11 : tx + 1;
                ctx.fill(knob, ty + 1, knob + 8, ty + 9, 0xFFFFFFFF);
            }
            super.render(ctx, mouseX, mouseY, delta);
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            double mx = click.x(), my = click.y();
            int x = px(), y = py();

            for (int i = 0; i < CATEGORIES.length; i++) {
                int cy = y + 34 + i * 20;
                if (mx >= x + 4 && mx <= x + SIDE - 4 && my >= cy - 3 && my <= cy + 13) {
                    selected = i;
                    return true;
                }
            }
            List<Feature> mods = current();
            for (int i = 0; i < mods.size(); i++) {
                int[] c = card(i);
                if (mx >= c[0] && mx <= c[0] + c[2] && my >= c[1] && my <= c[1] + c[3]) {
                    mods.get(i).toggle();
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}
