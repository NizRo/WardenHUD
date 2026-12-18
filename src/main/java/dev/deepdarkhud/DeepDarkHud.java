package dev.deepdarkhud;

import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipBlockStateContext;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SculkShriekerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public class DeepDarkHud implements ClientModInitializer {
    private static final int GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, RED = 0xFFFF5555, GRAY = 0xFFBBBBBB;

    private record Line(String text, int color) {}

    /* ---------- Настройки (config/deepdarkhud.properties) ---------- */
    static final class Config {
        static boolean enabled = true;
        static boolean wardenIcons = true;
        static boolean shriekerMarker = true;
        static boolean sensorInfo = true;
        static String language = "ru";

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("deepdarkhud.properties");
        }

        static void load() {
            Path f = file();
            if (!Files.exists(f)) {
                save();
                return;
            }
            try (Reader r = Files.newBufferedReader(f)) {
                Properties p = new Properties();
                p.load(r);
                enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
                wardenIcons = Boolean.parseBoolean(p.getProperty("wardenIcons", "true"));
                shriekerMarker = Boolean.parseBoolean(p.getProperty("shriekerMarker", "true"));
                sensorInfo = Boolean.parseBoolean(p.getProperty("sensorInfo", "true"));
                language = "en".equals(p.getProperty("language")) ? "en" : "ru";
            } catch (IOException | RuntimeException e) {
                /* Оставляем значения по умолчанию. */
            }
        }

        static void save() {
            Properties p = new Properties();
            p.setProperty("enabled", String.valueOf(enabled));
            p.setProperty("wardenIcons", String.valueOf(wardenIcons));
            p.setProperty("shriekerMarker", String.valueOf(shriekerMarker));
            p.setProperty("sensorInfo", String.valueOf(sensorInfo));
            p.setProperty("language", language);
            try (Writer w = Files.newBufferedWriter(file())) {
                p.store(w, "Deep Dark HUD");
            } catch (IOException e) {
                /* Не страшно: настройки просто не сохранятся. */
            }
        }
    }

    /* ---------- Язык мода (не зависит от языка игры) ---------- */
    static final class Lang {
        private static Map<String, String> pairs(String... kv) {
            Map<String, String> m = new HashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
            return m;
        }

        private static final Map<String, String> RU = pairs(
                "warden", "Варден", "on", "ВКЛ", "off", "ВЫКЛ",
                "opt_mod", "Мод", "opt_warden", "Значки Вардена", "opt_shrieker", "Метка над крикуном",
                "opt_sensor", "Подсказки сенсора и крикуна", "opt_lang", "Язык", "lang_name", "Русский",
                "done", "Готово", "toast_on", "Deep Dark HUD: ВКЛ", "toast_off", "Deep Dark HUD: ВЫКЛ",
                "sensor_free", "Сенсор не связан с крикунами",
                "sensor_linked", "Связан с крикунами: %d (призывают: %d)",
                "shrieker_info", "Связанных сенсоров: %d",
                "shrieker_summon", ", призывает Вардена", "shrieker_nosummon", ", без призыва",
                "sonic_in", "В зоне");

        private static final Map<String, String> EN = pairs(
                "warden", "Warden", "on", "ON", "off", "OFF",
                "opt_mod", "Mod", "opt_warden", "Warden icons", "opt_shrieker", "Shrieker marker",
                "opt_sensor", "Sensor and shrieker info", "opt_lang", "Language", "lang_name", "English",
                "done", "Done", "toast_on", "Deep Dark HUD: ON", "toast_off", "Deep Dark HUD: OFF",
                "sensor_free", "Sensor is not linked to any shrieker",
                "sensor_linked", "Linked shriekers: %d (summon: %d)",
                "shrieker_info", "Linked sensors: %d",
                "shrieker_summon", ", summons a Warden", "shrieker_nosummon", ", no summon",
                "sonic_in", "In range");

        static String t(String key) {
            return ("en".equals(Config.language) ? EN : RU).getOrDefault(key, key);
        }
    }

    /* ---------- Экран настроек (кнопка «Настроить» в ModMenu) ---------- */
    public static class SettingsScreen extends Screen {
        private final Screen parent;

        public SettingsScreen(Screen parent) {
            super(Component.literal("Deep Dark HUD"));
            this.parent = parent;
        }

        private static Component state(String key, boolean on) {
            return Component.literal(Lang.t(key) + ": " + Lang.t(on ? "on" : "off"));
        }

        private void toggle(int y, String key, BooleanSupplier get, Consumer<Boolean> set) {
            addRenderableWidget(Button.builder(state(key, get.getAsBoolean()), b -> {
                set.accept(!get.getAsBoolean());
                Config.save();
                b.setMessage(state(key, get.getAsBoolean()));
            }).bounds(this.width / 2 - 100, y, 200, 20).build());
        }

        @Override
        protected void init() {
            int y = this.height / 6 + 8;
            toggle(y, "opt_mod", () -> Config.enabled, v -> Config.enabled = v);
            toggle(y + 26, "opt_warden", () -> Config.wardenIcons, v -> Config.wardenIcons = v);
            toggle(y + 52, "opt_shrieker", () -> Config.shriekerMarker, v -> Config.shriekerMarker = v);
            toggle(y + 78, "opt_sensor", () -> Config.sensorInfo, v -> Config.sensorInfo = v);
            addRenderableWidget(Button.builder(
                    Component.literal(Lang.t("opt_lang") + ": " + Lang.t("lang_name")), b -> {
                        Config.language = "ru".equals(Config.language) ? "en" : "ru";
                        Config.save();
                        Minecraft.getInstance().setScreen(new SettingsScreen(parent));
                    }).bounds(this.width / 2 - 100, y + 104, 200, 20).build());
            addRenderableWidget(Button.builder(Component.literal(Lang.t("done")), b -> onClose())
                    .bounds(this.width / 2 - 100, y + 140, 200, 20).build());
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.render(g, mouseX, mouseY, partialTick);
            String title = "Deep Dark HUD";
            Minecraft mc = Minecraft.getInstance();
            g.drawString(mc.font, title, (this.width - mc.font.width(title)) / 2, this.height / 6 - 12, 0xFFFFFFFF);
        }

        @Override
        public void onClose() {
            Config.save();
            Minecraft.getInstance().setScreen(parent);
        }
    }

    public static class ModMenuIntegration implements ModMenuApi {
        @Override
        public ConfigScreenFactory<?> getModConfigScreenFactory() {
            return SettingsScreen::new;
        }
    }

    /* ---------- Основная логика ---------- */
    private static KeyMapping toggleKey;

    private final List<BlockPos> sensors = new ArrayList<>();
    private final List<BlockPos> shriekers = new ArrayList<>();
    private final List<BlockPos> shrieking = new ArrayList<>();
    private List<Line> lines = List.of();
    private int ticks;
    private int wardenRed, wardenYellow, wardenSonic;
    private final Map<Integer, Double> wardenDistance = new HashMap<>();
    private final Map<Integer, Integer> approachTicks = new HashMap<>();
    private int attackTicks;
    private BlockPos attacked;
    private Object lastLevel;
    private String toast = "";
    private int toastTicks;

    @Override
    public void onInitializeClient() {
        Config.load();
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("deepdarkhud", "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.deepdarkhud.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        AttackBlockCallback.EVENT.register((player, level, hand, pos, side) -> {
            if (level.isClientSide()) {
                attacked = pos.immutable();
                attackTicks = 30;
            }
            return InteractionResult.PASS;
        });
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("deepdarkhud", "hud"), this::render);
    }

    private void reset() {
        lines = List.of();
        wardenRed = 0;
        wardenYellow = 0;
        wardenSonic = 0;
        wardenDistance.clear();
        approachTicks.clear();
        sensors.clear();
        shriekers.clear();
        shrieking.clear();
        ticks = 0;
    }

    private void tick(Minecraft mc) {
        while (toggleKey.consumeClick()) {
            Config.enabled = !Config.enabled;
            Config.save();
            toast = Lang.t(Config.enabled ? "toast_on" : "toast_off");
            toastTicks = 40;
        }
        if (toastTicks > 0) toastTicks--;

        if (!Config.enabled || mc.level == null || mc.player == null
                || !mc.level.getBiome(mc.player.blockPosition()).is(Biomes.DEEP_DARK)) {
            reset();
            return;
        }
        if (lastLevel != mc.level) {
            lastLevel = mc.level;
            ticks = 0;
            wardenDistance.clear();
            approachTicks.clear();
        }
        if (Config.wardenIcons) {
            if (ticks % 5 == 0) checkWardens(mc);
        } else {
            wardenRed = 0;
            wardenYellow = 0;
            wardenSonic = 0;
        }
        if (attackTicks > 0) attackTicks--;
        if (ticks++ % 10 == 0) scan(mc);
        if (ticks % 2 == 0) updateMarkers(mc);
        if (ticks % 2 == 0 || lines.isEmpty()) update(mc);
    }

    private static boolean isSensor(BlockState s) {
        return s.is(Blocks.SCULK_SENSOR) || s.is(Blocks.CALIBRATED_SCULK_SENSOR);
    }

    /* Секции без скалка пропускаются по палитре, поэтому сканирование дешёвое. */
    private void scan(Minecraft mc) {
        sensors.clear();
        shriekers.clear();
        BlockPos p = mc.player.blockPosition();
        for (int cx = (p.getX() - 30) >> 4; cx <= (p.getX() + 30) >> 4; cx++) {
            for (int cz = (p.getZ() - 30) >> 4; cz <= (p.getZ() + 30) >> 4; cz++) {
                LevelChunk chunk = mc.level.getChunk(cx, cz);
                for (int i = 0; i < chunk.getSectionsCount(); i++) {
                    int baseY = mc.level.getSectionYFromSectionIndex(i) << 4;
                    if (baseY + 15 < p.getY() - 30 || baseY > p.getY() + 30) continue;
                    LevelChunkSection section = chunk.getSection(i);
                    if (!section.maybeHas(s -> isSensor(s) || s.is(Blocks.SCULK_SHRIEKER))) continue;
                    for (int x = 0; x < 16; x++)
                        for (int y = 0; y < 16; y++)
                            for (int z = 0; z < 16; z++) {
                                BlockState s = section.getBlockState(x, y, z);
                                if (isSensor(s)) sensors.add(new BlockPos((cx << 4) + x, baseY + y, (cz << 4) + z));
                                else if (s.is(Blocks.SCULK_SHRIEKER)) shriekers.add(new BlockPos((cx << 4) + x, baseY + y, (cz << 4) + z));
                            }
                }
            }
        }
    }

    /* Та же проверка шерсти на пути, что и в игре. */
    private static boolean occluded(Minecraft mc, BlockPos from, BlockPos to) {
        Vec3 start = Vec3.atCenterOf(from), end = Vec3.atCenterOf(to);
        for (Direction d : Direction.values()) {
            if (mc.level.isBlockInLine(new ClipBlockStateContext(start.relative(d, 1.0E-5), end,
                    s -> s.is(BlockTags.OCCLUDES_VIBRATION_SIGNALS))).getType() != HitResult.Type.BLOCK) return false;
        }
        return true;
    }

    private static boolean linked(Minecraft mc, BlockPos sensor, BlockPos shrieker) {
        return sensor.distSqr(shrieker) <= 64 && mc.level.getBlockState(shrieker).is(Blocks.SCULK_SHRIEKER)
                && !occluded(mc, sensor, shrieker);
    }

    private static boolean canSummon(Minecraft mc, BlockPos shrieker) {
        BlockState s = mc.level.getBlockState(shrieker);
        return s.is(Blocks.SCULK_SHRIEKER) && s.getValue(SculkShriekerBlock.CAN_SUMMON);
    }

    /* true: действие в точке pos может дойти до крикуна или Вардена. */
    private boolean dangerous(Minecraft mc, BlockPos pos, boolean breaking) {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.getType() == EntityType.WARDEN && e.blockPosition().distSqr(pos) <= 256
                    && !occluded(mc, pos, e.blockPosition())) return true;
        }
        for (BlockPos sensor : sensors) {
            BlockState s = mc.level.getBlockState(sensor);
            if (!isSensor(s) || (breaking && sensor.equals(pos))) continue;
            int r = s.is(Blocks.CALIBRATED_SCULK_SENSOR) ? 16 : 8;
            if (sensor.distSqr(pos) > r * r || occluded(mc, pos, sensor)) continue;
            for (BlockPos sh : shriekers) {
                if (linked(mc, sensor, sh)) return true;
            }
        }
        return false;
    }

    /* Услышит ли шум в точке pos сенсор (в своём радиусе) или Варден рядом. Крикуны тут не важны. */
    private boolean heardByAny(Minecraft mc, BlockPos pos) {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.getType() == EntityType.WARDEN && e.blockPosition().distSqr(pos) <= 256) return true;
        }
        for (BlockPos sensor : sensors) {
            BlockState s = mc.level.getBlockState(sensor);
            if (!isSensor(s)) continue;
            int r = s.is(Blocks.CALIBRATED_SCULK_SENSOR) ? 16 : 8;
            if (sensor.distSqr(pos) <= r * r) return true;
        }
        return false;
    }

    /* Шерсть беззвучна, но прицепленная к ней скалковая жила отвалится вместе с ней и пошумит. */
    private boolean veinNoisy(Minecraft mc, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos vein = pos.relative(d);
            BlockState n = mc.level.getBlockState(vein);
            if (n.is(Blocks.SCULK_VEIN) && MultifaceBlock.hasFace(n, d.getOpposite()) && heardByAny(mc, vein)) return true;
        }
        return false;
    }

    private static Line icon(boolean danger) {
        return danger ? new Line("\u00a7l!", RED) : new Line("\u00a7l\u2714", GREEN);
    }

    /* Цель Вардена клиенту не передаётся: смотрим на уровень злости, позу и движение. */
    private void checkWardens(Minecraft mc) {
        int red = 0, yellow = 0, sonic = 0;
        Set<Integer> seen = new HashSet<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof Warden warden)) continue;
            int id = warden.getId();
            seen.add(id);
            double d = warden.distanceTo(mc.player);
            Double before = wardenDistance.put(id, d);
            /* Помним сближение 1,5 с, чтобы значок не мигал на коротких остановках. */
            int left = Math.max(0, approachTicks.getOrDefault(id, 0) - 5);
            double moved = Math.sqrt(warden.distanceToSqr(warden.xOld, warden.yOld, warden.zOld));
            if (before != null && before - d > 0.3 && moved > 0.01) left = 30;
            approachTicks.put(id, left);
            if (d > 64) continue;
            int anger = warden.getClientAngerLevel();
            if (anger >= 80) {
                red++;
                /* Звуковой удар: 15 блоков по горизонтали и 20 по вертикали, бьёт сквозь стены. */
                double dx = mc.player.getX() - warden.getX(), dz = mc.player.getZ() - warden.getZ();
                if (dx * dx + dz * dz < 225.0 && Math.abs(mc.player.getY() - warden.getY()) < 20.0) sonic++;
            }
            else if (anger >= 40 || left > 0 || warden.hasPose(Pose.SNIFFING)) yellow++;
        }
        wardenDistance.keySet().retainAll(seen);
        approachTicks.keySet().retainAll(seen);
        wardenRed = red;
        wardenYellow = yellow;
        wardenSonic = sonic;
    }

    /* Крикуны, которые кричат прямо сейчас (SHRIEKING длится около 4,5 секунды). */
    private void updateMarkers(Minecraft mc) {
        shrieking.clear();
        if (!Config.shriekerMarker) return;
        for (BlockPos p : shriekers) {
            BlockState s = mc.level.getBlockState(p);
            if (s.is(Blocks.SCULK_SHRIEKER) && s.getValue(SculkShriekerBlock.SHRIEKING)) shrieking.add(p);
        }
    }

    private void update(Minecraft mc) {
        List<Line> out = new ArrayList<>();
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            lines = out;
            return;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        ItemStack held = mc.player.getMainHandItem();
        boolean tool = held.is(ItemTags.PICKAXES) || held.is(ItemTags.AXES)
                || held.is(ItemTags.SHOVELS) || held.is(ItemTags.HOES) || held.is(Items.SHEARS);
        boolean chest = state.getBlock() instanceof ChestBlock || state.getBlock() instanceof EnderChestBlock;
        boolean attacking = (attackTicks > 0 && pos.equals(attacked))
                || (mc.screen == null && mc.options.keyAttack.isDown());

        /* brk: ломание, use: открыть сундук или поставить блок. true значит опасно. */
        /* С инструментом в руке на сундуке показываем только «можно ли открыть». */
        Boolean brk = null, use = null;
        if ((attacking || (tool && !chest)) && state.getDestroySpeed(mc.level, pos) >= 0) {
            brk = state.is(BlockTags.DAMPENS_VIBRATIONS) ? veinNoisy(mc, pos) : dangerous(mc, pos, true);
        }
        if (!attacking) {
            if (state.getBlock() instanceof ChestBlock) {
                boolean bad = ChestBlock.isChestBlockedAt(mc.level, pos) || dangerous(mc, pos, false);
                if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                    BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
                    bad |= ChestBlock.isChestBlockedAt(mc.level, other) || dangerous(mc, other, false);
                }
                use = bad;
            } else if (state.getBlock() instanceof EnderChestBlock) {
                boolean blocked = mc.level.getBlockState(pos.above()).isRedstoneConductor(mc.level, pos.above());
                use = blocked || dangerous(mc, pos, false);
            } else if (held.getItem() instanceof BlockItem item
                    && !item.getBlock().defaultBlockState().is(BlockTags.DAMPENS_VIBRATIONS)) {
                BlockPos place = state.canBeReplaced() ? pos : pos.relative(hit.getDirection());
                use = dangerous(mc, place, false);
            }
        }
        if (brk != null) {
            out.add(icon(brk));
        } else if (use != null) {
            out.add(icon(use));
        }

        if (Config.sensorInfo) {
            if (isSensor(state)) {
                int all = 0, summon = 0;
                for (BlockPos sh : shriekers) {
                    if (linked(mc, pos, sh)) {
                        all++;
                        if (canSummon(mc, sh)) summon++;
                    }
                }
                out.add(all == 0 ? new Line(Lang.t("sensor_free"), GREEN)
                        : new Line(String.format(Lang.t("sensor_linked"), all, summon), summon > 0 ? RED : YELLOW));
            } else if (state.is(Blocks.SCULK_SHRIEKER)) {
                long n = sensors.stream().filter(s -> isSensor(mc.level.getBlockState(s)) && linked(mc, s, pos)).count();
                out.add(new Line(String.format(Lang.t("shrieker_info"), n)
                        + Lang.t(state.getValue(SculkShriekerBlock.CAN_SUMMON) ? "shrieker_summon" : "shrieker_nosummon"), GRAY));
            }
        }
        lines = out;
    }

    /* ---------- Отрисовка ---------- */
    private static void drawLine(GuiGraphics g, Minecraft mc, String text, int color, int y) {
        int w = mc.font.width(text);
        int x = (g.guiWidth() - w) / 2;
        g.fill(x - 3, y - 2, x + w + 3, y + 9, 0x90000000);
        g.drawString(mc.font, text, x, y, color);
    }

    private static String wardenText(int count) {
        return "\u00a7l! " + Lang.t("warden") + (count > 1 ? " x" + count : "");
    }

    /* Красный «!» из прямоугольников: размер зависит от расстояния. */
    private static void drawBang(GuiGraphics g, int cx, int bottomY, int u) {
        int barH = 3 * u, gap = u, total = barH + gap + u;
        int x = cx - u / 2, y = bottomY - total;
        g.fill(x - 1, y - 1, x + u + 1, y + barH + 1, 0xFF000000);
        g.fill(x - 1, y + barH + gap - 1, x + u + 1, y + total + 1, 0xFF000000);
        g.fill(x, y, x + u, y + barH, RED);
        g.fill(x, y + barH + gap, x + u, y + total, RED);
    }

    /* Переводим точку мира в координаты экрана (вид от первого лица). */
    private void drawMarkers(Minecraft mc, GuiGraphics g, float pt) {
        if (shrieking.isEmpty() || mc.player == null || !mc.options.getCameraType().isFirstPerson()) return;
        Vec3 eye = mc.player.getEyePosition(pt);
        Vec3 f = mc.player.getViewVector(pt);
        Vec3 right = f.cross(new Vec3(0, 1, 0));
        double rl = right.length();
        if (rl < 1.0E-4) return;
        right = right.scale(1.0 / rl);
        Vec3 up = right.cross(f);
        double tan = Math.tan(Math.toRadians(mc.options.fov().get()) / 2.0);
        int w = g.guiWidth(), h = g.guiHeight();
        for (BlockPos p : shrieking) {
            Vec3 d = new Vec3(p.getX() + 0.5, p.getY() + 1.3, p.getZ() + 0.5).subtract(eye);
            double z = d.dot(f);
            double dist = d.length();
            if (z < 0.5 || dist > 48) continue;
            int sx = (int) (w / 2.0 + d.dot(right) / z * (h / 2.0) / tan);
            int sy = (int) (h / 2.0 - d.dot(up) / z * (h / 2.0) / tan);
            drawBang(g, sx, sy, (int) Math.max(2, Math.min(5, Math.round(48 / Math.max(dist, 6)))));
        }
    }

    private void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui) return;
        if (toastTicks > 0) drawLine(g, mc, toast, GRAY, 24);
        if (!Config.enabled) return;
        drawMarkers(mc, g, delta.getGameTimeDeltaPartialTick(false));

        List<Line> shown = new ArrayList<>(lines.size() + 2);
        if (Config.wardenIcons) {
            if (wardenRed > 0) {
                shown.add(new Line(wardenText(wardenRed), RED));
                if (wardenSonic > 0) shown.add(new Line("\u00a7l! " + Lang.t("sonic_in")
                        + (wardenSonic > 1 ? " x" + wardenSonic : ""), RED));
            }
            if (wardenYellow > 0) shown.add(new Line(wardenText(wardenYellow), YELLOW));
        }
        shown.addAll(lines);
        int y = g.guiHeight() - 72 - (shown.size() - 1) * 11;
        for (Line line : shown) {
            drawLine(g, mc, line.text(), line.color(), y);
            y += 11;
        }
    }
}
