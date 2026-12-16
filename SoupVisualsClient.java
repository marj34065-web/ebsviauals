package dev.soupvisuals;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public class SoupVisualsClient implements ClientModInitializer {
    public static final String MOD_ID = "soupvisuals";

    @Override
    public void onInitializeClient() {
        Manager.init();

        // Меню: Right Shift или команда /sv (удобно на планшете)
        KeyBinding open = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.soupvisuals.open", InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT, KeyBinding.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (open.wasPressed()) mc.setScreen(new ClickGui());
            if (mc.player == null || mc.world == null) return;
            for (Feature f : Manager.all()) if (f.isEnabled()) f.onTick(mc);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("sv").executes(ctx -> {
                    MinecraftClient mc = ctx.getSource().getClient();
                    mc.send(() -> mc.setScreen(new ClickGui()));
                    return 1;
                })));

        // Удар по сущности (только на клиенте)
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (world.isClient()) {
                MinecraftClient mc = MinecraftClient.getInstance();
                for (Feature f : Manager.all()) if (f.isEnabled()) f.onAttack(mc, entity);
            }
            return ActionResult.PASS;
        });

        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                Identifier.of(MOD_ID, "hud"),
                (context, tickCounter) -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc.player == null || mc.options.hudHidden) return;
                    for (Feature f : Manager.all()) if (f.isEnabled()) f.onHud(context, mc);
                });
    }

    // ===================== Цвет =====================

    static int hsv(float h, float s, float v) {
        float c = v * s;
        float hp = (h % 360f) / 60f;
        float x = c * (1 - Math.abs(hp % 2 - 1));
        float r = 0, g = 0, b = 0;
        switch ((int) hp) {
            case 0: r = c; g = x; break;
            case 1: r = x; g = c; break;
            case 2: g = c; b = x; break;
            case 3: g = x; b = c; break;
            case 4: r = x; b = c; break;
            default: r = c; b = x; break;
        }
        float m = v - c;
        return ((int) ((r + m) * 255) << 16) | ((int) ((g + m) * 255) << 8) | (int) ((b + m) * 255);
    }

    // ===================== Настройки =====================

    public abstract static class Setting {
        public final String name;
        protected Setting(String name) { this.name = name; }
        abstract String save();
        abstract void load(String s);
    }

    public static class Bool extends Setting {
        public boolean value;
        public Bool(String name, boolean v) { super(name); this.value = v; }
        String save() { return String.valueOf(value); }
        void load(String s) { value = Boolean.parseBoolean(s); }
    }

    public static class Num extends Setting {
        public final float min, max;
        public float value;
        public Num(String name, float min, float max, float v) { super(name); this.min = min; this.max = max; this.value = v; }
        String save() { return String.valueOf(value); }
        void load(String s) {
            try { value = Math.max(min, Math.min(max, Float.parseFloat(s))); } catch (NumberFormatException ignored) {}
        }
        float fraction() { return (value - min) / (max - min); }
        void setFraction(float f) { value = min + Math.max(0f, Math.min(1f, f)) * (max - min); }
    }

    public static class Mode extends Setting {
        public final String[] modes;
        public int index;
        public Mode(String name, String[] modes, int index) { super(name); this.modes = modes; this.index = index; }
        String save() { return String.valueOf(index); }
        void load(String s) {
            try { int i = Integer.parseInt(s); if (i >= 0 && i < modes.length) index = i; } catch (NumberFormatException ignored) {}
        }
        void next() { index = (index + 1) % modes.length; }
        String current() { return modes[index]; }
    }

    public static class Hue extends Setting {
        public float value; // 0..360
        public Hue(String name, float v) { super(name); this.value = v; }
        String save() { return String.valueOf(value); }
        void load(String s) {
            try { value = Math.max(0f, Math.min(359.9f, Float.parseFloat(s))); } catch (NumberFormatException ignored) {}
        }
        public int rgb() { return hsv(value, 0.75f, 1f); }
        float fraction() { return value / 360f; }
        void setFraction(float f) { value = Math.max(0f, Math.min(0.999f, f)) * 360f; }
    }

    // ===================== Модули =====================

    public abstract static class Feature {
        public final String name;
        public final String description;
        public final String category;
        public final List<Setting> settings = new ArrayList<>();
        private boolean enabled;

        protected Feature(String name, String description, String category, boolean enabledByDefault) {
            this.name = name;
            this.description = description;
            this.category = category;
            this.enabled = enabledByDefault;
        }

        protected <T extends Setting> T add(T s) { settings.add(s); return s; }

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; Manager.save(); }
        public void toggle() { setEnabled(!enabled); }

        public void onHud(DrawContext ctx, MinecraftClient mc) {}
        public void onTick(MinecraftClient mc) {}
        public void onAttack(MinecraftClient mc, Entity target) {}
    }

    public static final class Manager {
        private static final List<Feature> LIST = new ArrayList<>();
        private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("soupvisuals.properties");

        private Manager() {}

        static void init() {
            LIST.add(new TargetEsp());
            LIST.add(new Watermark());
            LIST.add(new SoupCounter());
            LIST.add(new HpBar());
            LIST.add(new HitSound());
            load();
        }

        public static List<Feature> all() { return LIST; }

        public static void save() {
            Properties p = new Properties();
            for (Feature f : LIST) {
                p.setProperty(f.name, String.valueOf(f.enabled));
                for (Setting s : f.settings) p.setProperty(f.name + "." + s.name, s.save());
            }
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
                for (Setting s : f.settings) {
                    String sv = p.getProperty(f.name + "." + s.name);
                    if (sv != null) s.load(sv);
                }
            }
        }
    }

    // --- Target ESP: вращающееся кольцо частиц вокруг цели, по которой бьёшь ---
    public static class TargetEsp extends Feature {
        public final Hue color = add(new Hue("Цвет", 270f));
        public final Num size = add(new Num("Размер", 0.5f, 2f, 1f));
        public final Num time = add(new Num("Время, сек", 1f, 10f, 4f));
        public final Mode style = add(new Mode("Стиль", new String[]{"Кольцо", "Спираль"}, 0));

        private LivingEntity target;
        private long lastHit;
        private int tick;

        public TargetEsp() { super("TargetESP", "Кольцо вокруг цели", "Визуалы", true); }

        @Override
        public void onAttack(MinecraftClient mc, Entity e) {
            if (e instanceof LivingEntity le) {
                target = le;
                lastHit = System.currentTimeMillis();
            }
        }

        @Override
        public void onTick(MinecraftClient mc) {
            tick++;
            if (target == null) return;
            if (target.isRemoved() || !target.isAlive()
                    || System.currentTimeMillis() - lastHit > time.value * 1000f) {
                target = null;
                return;
            }
            double h = target.getHeight();
            double r = (target.getWidth() * 0.5 + 0.35) * size.value;
            double phase = style.index == 0 ? (Math.sin(tick * 0.12) + 1.0) / 2.0 : (tick * 0.04) % 1.0;
            double y = target.getY() + h * phase;
            int rgb = color.rgb();
            for (int i = 0; i < 6; i++) {
                double a = tick * 0.3 + i * Math.PI / 3.0;
                mc.world.addParticleClient(new DustParticleEffect(rgb, 0.8f),
                        target.getX() + Math.cos(a) * r, y, target.getZ() + Math.sin(a) * r, 0, 0, 0);
            }
        }
    }

    // --- Свой звук удара (не из Minecraft): hit1..hit5.ogg ---
    public static class HitSound extends Feature {
        public final Mode sound = add(new Mode("Звук", new String[]{"Звук 1", "Звук 2", "Звук 3", "Звук 4", "Звук 5"}, 0));
        public final Num volume = add(new Num("Громкость", 0.1f, 2f, 1f));
        public final Num pitch = add(new Num("Тон", 0.5f, 2f, 1f));

        public HitSound() { super("HitSound", "Свой звук при ударе", "Утилиты", true); }

        @Override
        public void onAttack(MinecraftClient mc, Entity e) {
            if (!(e instanceof LivingEntity)) return;
            SoundEvent ev = SoundEvent.of(Identifier.of(MOD_ID, "hit" + (sound.index + 1)));
            mc.getSoundManager().play(PositionedSoundInstance.master(RegistryEntry.of(ev), pitch.value, volume.value));
        }
    }

    public static class Watermark extends Feature {
        public final Hue accent = add(new Hue("Цвет", 250f));

        public Watermark() { super("Watermark", "Название и FPS", "Худ", true); }

        @Override
        public void onHud(DrawContext ctx, MinecraftClient mc) {
            String text = "SoupVisuals | " + mc.getCurrentFps() + " fps";
            int w = mc.textRenderer.getWidth(text) + 10;
            ctx.fill(4, 4, 4 + w, 18, 0xB0101014);
            ctx.fill(4, 4, 6, 18, 0xFF000000 | accent.rgb());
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
        private static final int PW = 360, PH = 210, SIDE = 96;
        private static final int BAR_OFF = 104, BAR_W = 110;
        private static int selected = 0;

        private Feature opened = null;
        private final long openedAt = System.currentTimeMillis();
        private final Map<Feature, Float> anim = new HashMap<>();

        public ClickGui() { super(Text.literal("SoupVisuals")); }

        private int px() { return (width - PW) / 2; }
        private int py() { return (height - PH) / 2; }

        private static int al(int argb, float f) {
            int a = (int) (((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, f)));
            return (a << 24) | (argb & 0xFFFFFF);
        }

        private float appear() {
            float k = Math.min(1f, (System.currentTimeMillis() - openedAt) / 220f);
            return 1f - (1f - k) * (1f - k) * (1f - k);
        }

        private List<Feature> current() {
            List<Feature> list = new ArrayList<>();
            for (Feature f : Manager.all()) if (f.category.equals(CATEGORIES[selected])) list.add(f);
            return list;
        }

        private int[] card(int i, int baseY) {
            int col = i % 2, row = i / 2;
            return new int[]{px() + SIDE + 10 + col * 126, baseY + 30 + row * 34, 118, 28};
        }

        private int rowY(int i, int baseY) { return baseY + 36 + i * 24; }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            float t = appear();
            int x = px();
            int y = py() + (int) ((1f - t) * 14);
            int cx = x + SIDE + 10;

            ctx.fill(x, y, x + PW, y + PH, al(0xEE14141A, t));
            ctx.fill(x, y, x + SIDE, y + PH, al(0xEE0E0E12, t));
            ctx.drawTextWithShadow(textRenderer, "SoupVisuals", x + 10, y + 10, al(0xFFFFFFFF, t));

            for (int i = 0; i < CATEGORIES.length; i++) {
                int cy = y + 34 + i * 20;
                boolean sel = i == selected;
                if (sel) {
                    ctx.fill(x + 4, cy - 3, x + SIDE - 4, cy + 13, al(0xFF22222C, t));
                    ctx.fill(x + 4, cy - 3, x + 6, cy + 13, al(0xFF7C6CFF, t));
                }
                ctx.drawTextWithShadow(textRenderer, CATEGORIES[i], x + 12, cy + 1, al(sel ? 0xFFFFFFFF : 0xFF8888A0, t));
            }

            if (opened == null) renderGrid(ctx, t, y, cx);
            else renderSettings(ctx, t, y, cx);

            super.render(ctx, mouseX, mouseY, delta);
        }

        private void renderGrid(DrawContext ctx, float t, int y, int cx) {
            ctx.drawTextWithShadow(textRenderer, CATEGORIES[selected], cx, y + 12, al(0xFFFFFFFF, t));
            List<Feature> mods = current();
            if (mods.isEmpty()) {
                ctx.drawTextWithShadow(textRenderer, "Пока пусто, скоро добавим", cx, y + 36, al(0xFF8888A0, t));
            }
            for (int i = 0; i < mods.size(); i++) {
                Feature m = mods.get(i);
                int[] c = card(i, y);
                ctx.fill(c[0], c[1], c[0] + c[2], c[1] + c[3], al(0xFF1E1E26, t));
                ctx.drawTextWithShadow(textRenderer, m.name, c[0] + 6, c[1] + 5, al(0xFFFFFFFF, t));
                String d = m.description;
                if (textRenderer.getWidth(d) > 72) d = textRenderer.trimToWidth(d, 66) + "...";
                ctx.drawTextWithShadow(textRenderer, d, c[0] + 6, c[1] + 16, al(0xFF8888A0, t));
                drawSwitch(ctx, c[0] + c[2] - 26, c[1] + 4, m, t);
                if (!m.settings.isEmpty()) {
                    ctx.drawTextWithShadow(textRenderer, ">", c[0] + c[2] - 10, c[1] + 17, al(0xFF7C6CFF, t));
                }
            }
        }

        private void drawSwitch(DrawContext ctx, int tx, int ty, Feature m, float t) {
            float target = m.isEnabled() ? 1f : 0f;
            float cur = anim.getOrDefault(m, target);
            cur += (target - cur) * 0.3f;
            anim.put(m, cur);
            int off = 0xFF3A3A46, on = 0xFF7C6CFF;
            int r = (int) (((off >> 16) & 0xFF) + (((on >> 16) & 0xFF) - ((off >> 16) & 0xFF)) * cur);
            int g = (int) (((off >> 8) & 0xFF) + (((on >> 8) & 0xFF) - ((off >> 8) & 0xFF)) * cur);
            int b = (int) ((off & 0xFF) + ((on & 0xFF) - (off & 0xFF)) * cur);
            ctx.fill(tx, ty, tx + 20, ty + 10, al(0xFF000000 | (r << 16) | (g << 8) | b, t));
            int knob = tx + 1 + (int) (10 * cur);
            ctx.fill(knob, ty + 1, knob + 8, ty + 9, al(0xFFFFFFFF, t));
        }

        private void renderSettings(DrawContext ctx, float t, int y, int cx) {
            ctx.drawTextWithShadow(textRenderer, "< Назад", cx, y + 12, al(0xFF7C6CFF, t));
            ctx.drawTextWithShadow(textRenderer, opened.name, cx + 60, y + 12, al(0xFFFFFFFF, t));

            // Строка 0: включено
            int ry = rowY(0, y);
            ctx.fill(cx, ry, cx + 244, ry + 20, al(0xFF1E1E26, t));
            ctx.drawTextWithShadow(textRenderer, "Включено", cx + 6, ry + 6, al(0xFFFFFFFF, t));
            drawSwitch(ctx, cx + 244 - 28, ry + 5, opened, t);

            for (int i = 0; i < opened.settings.size(); i++) {
                Setting s = opened.settings.get(i);
                ry = rowY(i + 1, y);
                ctx.fill(cx, ry, cx + 244, ry + 20, al(0xFF1E1E26, t));
                ctx.drawTextWithShadow(textRenderer, s.name, cx + 6, ry + 6, al(0xFFFFFFFF, t));

                if (s instanceof Bool b) {
                    ctx.fill(cx + 244 - 28, ry + 5, cx + 244 - 8, ry + 15, al(b.value ? 0xFF7C6CFF : 0xFF3A3A46, t));
                    int kx = b.value ? cx + 244 - 17 : cx + 244 - 27;
                    ctx.fill(kx, ry + 6, kx + 8, ry + 14, al(0xFFFFFFFF, t));
                } else if (s instanceof Mode m) {
                    String v = m.current();
                    ctx.drawTextWithShadow(textRenderer, v, cx + 244 - 8 - textRenderer.getWidth(v), ry + 6, al(0xFF7C6CFF, t));
                } else if (s instanceof Num n) {
                    int bx = cx + BAR_OFF;
                    ctx.fill(bx, ry + 8, bx + BAR_W, ry + 12, al(0xFF3A3A46, t));
                    ctx.fill(bx, ry + 8, bx + (int) (BAR_W * n.fraction()), ry + 12, al(0xFF7C6CFF, t));
                    String v = String.format("%.1f", n.value);
                    ctx.drawTextWithShadow(textRenderer, v, bx + BAR_W + 8, ry + 6, al(0xFFFFFFFF, t));
                } else if (s instanceof Hue h) {
                    int bx = cx + BAR_OFF;
                    for (int k = 0; k < 22; k++) {
                        ctx.fill(bx + k * 5, ry + 8, bx + k * 5 + 5, ry + 12, al(0xFF000000 | hsv(k * 360f / 22f, 0.75f, 1f), t));
                    }
                    int mx = bx + (int) (BAR_W * h.fraction());
                    ctx.fill(mx - 1, ry + 5, mx + 1, ry + 15, al(0xFFFFFFFF, t));
                    ctx.fill(bx + BAR_W + 8, ry + 5, bx + BAR_W + 22, ry + 15, al(0xFF000000 | h.rgb(), t));
                }
            }
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            double mx = click.x(), my = click.y();
            int x = px(), y = py();
            int cx = x + SIDE + 10;

            // категории
            for (int i = 0; i < CATEGORIES.length; i++) {
                int cy = y + 34 + i * 20;
                if (mx >= x + 4 && mx <= x + SIDE - 4 && my >= cy - 3 && my <= cy + 13) {
                    selected = i;
                    opened = null;
                    return true;
                }
            }

            if (opened == null) {
                List<Feature> mods = current();
                for (int i = 0; i < mods.size(); i++) {
                    int[] c = card(i, y);
                    if (mx >= c[0] && mx <= c[0] + c[2] && my >= c[1] && my <= c[1] + c[3]) {
                        Feature m = mods.get(i);
                        boolean onSwitch = mx >= c[0] + c[2] - 30;
                        if (onSwitch || m.settings.isEmpty()) m.toggle();
                        else opened = m;
                        return true;
                    }
                }
            } else {
                if (mx >= cx && mx <= cx + 56 && my >= y + 8 && my <= y + 24) {
                    opened = null;
                    return true;
                }
                int ry = rowY(0, y);
                if (mx >= cx && mx <= cx + 244 && my >= ry && my <= ry + 20) {
                    opened.toggle();
                    return true;
                }
                for (int i = 0; i < opened.settings.size(); i++) {
                    Setting s = opened.settings.get(i);
                    ry = rowY(i + 1, y);
                    if (my < ry || my > ry + 20 || mx < cx || mx > cx + 244) continue;
                    if (s instanceof Bool b) {
                        b.value = !b.value;
                    } else if (s instanceof Mode m) {
                        m.next();
                    } else if (s instanceof Num n) {
                        if (mx >= cx + BAR_OFF - 4 && mx <= cx + BAR_OFF + BAR_W + 4)
                            n.setFraction((float) ((mx - (cx + BAR_OFF)) / BAR_W));
                    } else if (s instanceof Hue h) {
                        if (mx >= cx + BAR_OFF - 4 && mx <= cx + BAR_OFF + BAR_W + 4)
                            h.setFraction((float) ((mx - (cx + BAR_OFF)) / BAR_W));
                    }
                    Manager.save();
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}
