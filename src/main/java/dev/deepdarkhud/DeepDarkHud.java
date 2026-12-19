package dev.deepdarkhud;

import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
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
import net.minecraft.world.item.Item;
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
        static boolean veinCheck = true;
        static String language = "ru";
        /* Растёт при каждом сохранении: по нему сбрасывается кэш подсказок. */
        static int rev;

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
                veinCheck = Boolean.parseBoolean(p.getProperty("veinCheck", "true"));
                language = "en".equals(p.getProperty("language")) ? "en" : "ru";
            } catch (IOException | RuntimeException e) {
                /* Оставляем значения по умолчанию. */
            }
        }

        static void save() {
            rev++;
            Properties p = new Properties();
            p.setProperty("enabled", String.valueOf(enabled));
            p.setProperty("wardenIcons", String.valueOf(wardenIcons));
            p.setProperty("shriekerMarker", String.valueOf(shriekerMarker));
            p.setProperty("sensorInfo", String.valueOf(sensorInfo));
            p.setProperty("veinCheck", String.valueOf(veinCheck));
            p.setProperty("language", language);
            try (Writer w = Files.newBufferedWriter(file())) {
                p.store(w, "Deep Dark HUD");
            } catch (IOException e) {
                /* Не страшно: настройки просто не сохранятся. */
            }
        }
    }

    /* ---------- Язык мода: тексты лежат в assets/deepdarkhud/lang/*.json ---------- */
    static final class Lang {
        private static final Map<String, Map<String, String>> CACHE = new HashMap<>();

        private static Map<String, String> load(String code) {
            Map<String, String> m = new HashMap<>();
            String file = "/assets/deepdarkhud/lang/" + ("en".equals(code) ? "en_us" : "ru_ru") + ".json";
            try (InputStream in = DeepDarkHud.class.getResourceAsStream(file)) {
                if (in != null) {
                    JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (Map.Entry<String, JsonElement> e : o.entrySet()) m.put(e.getKey(), e.getValue().getAsString());
                }
            } catch (IOException | RuntimeException e) {
                /* Файла нет или он повреждён: вместо текста будет виден ключ. */
            }
            return m;
        }

        static String t(String key) {
            String code = "en".equals(Config.language) ? "en" : "ru";
            return CACHE.computeIfAbsent(code, Lang::load).getOrDefault("deepdarkhud." + key, key);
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
            int y = this.height / 6 + 4;
            toggle(y, "opt_mod", () -> Config.enabled, v -> Config.enabled = v);
            toggle(y + 24, "opt_warden", () -> Config.wardenIcons, v -> Config.wardenIcons = v);
            toggle(y + 48, "opt_shrieker", () -> Config.shriekerMarker, v -> Config.shriekerMarker = v);
            toggle(y + 72, "opt_sensor", () -> Config.sensorInfo, v -> Config.sensorInfo = v);
            toggle(y + 96, "opt_vein", () -> Config.veinCheck, v -> Config.veinCheck = v);
            addRenderableWidget(Button.builder(
                    Component.literal(Lang.t("opt_lang") + ": " + Lang.t("lang_name")), b -> {
                        Config.language = "ru".equals(Config.language) ? "en" : "ru";
                        Config.save();
                        Minecraft.getInstance().setScreen(new SettingsScreen(parent));
                    }).bounds(this.width / 2 - 100, y + 120, 200, 20).build());
            addRenderableWidget(Button.builder(Component.literal(Lang.t("done")), b -> onClose())
                    .bounds(this.width / 2 - 100, y + 150, 200, 20).build());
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

    private static final int HOLD_TICKS = 40; /* метка над крикуном висит ещё 2 секунды после крика */

    /* Опубликованные результаты сканирования и буферы, которые заполняются понемногу, по несколько столбцов чанков за тик. */
    private final List<BlockPos> sensors = new ArrayList<>();
    private final List<BlockPos> shriekers = new ArrayList<>();
    private final List<BlockPos> sensorsNext = new ArrayList<>();
    private final List<BlockPos> shriekersNext = new ArrayList<>();
    private final List<int[]> scanQueue = new ArrayList<>();
    private int scanPos, scanYMin, scanYMax;
    private int scanGen; /* 0 = первое сканирование ещё не закончено, показывать нечего */

    private final Map<BlockPos, Integer> markers = new HashMap<>(); /* крикун -> сколько тиков ещё держать метку */
    private final List<Warden> wardens = new ArrayList<>(); /* Вардены в 64 блоках, обновляется раз в 5 тиков */
    private List<Line> lines = List.of();
    private record Key(BlockPos pos, BlockState state, Item item, Direction face, boolean attacking, int gen, int rev) {}
    private Key lastKey;
    private int ticks, biomeTimer;
    private boolean running, inDeep;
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
        lastKey = null;
        wardenRed = 0;
        wardenYellow = 0;
        wardenSonic = 0;
        wardenDistance.clear();
        approachTicks.clear();
        wardens.clear();
        sensors.clear();
        shriekers.clear();
        sensorsNext.clear();
        shriekersNext.clear();
        scanQueue.clear();
        scanPos = 0;
        scanGen = 0;
        markers.clear();
        ticks = 0;
    }

    private void stop() {
        if (!running) return;
        running = false;
        reset();
    }

    private void tick(Minecraft mc) {
        while (toggleKey.consumeClick()) {
            Config.enabled = !Config.enabled;
            Config.save();
            toast = Lang.t(Config.enabled ? "toast_on" : "toast_off");
            toastTicks = 40;
        }
        if (toastTicks > 0) toastTicks--;

        if (!Config.enabled || mc.level == null || mc.player == null) {
            biomeTimer = 0;
            stop();
            return;
        }
        if (lastLevel != mc.level) {
            lastLevel = mc.level;
            biomeTimer = 0;
            stop();
        }
        /* Биом проверяем раз в полсекунды: он меняется медленно. */
        if (biomeTimer-- <= 0) {
            biomeTimer = 10;
            inDeep = mc.level.getBiome(mc.player.blockPosition()).is(Biomes.DEEP_DARK);
        }
        if (!inDeep) {
            stop();
            return;
        }
        running = true;

        if (ticks % 5 == 0) checkWardens(mc);
        if (attackTicks > 0) attackTicks--;
        scanStep(mc);
        ticks++;
        if (ticks % 2 == 0) updateMarkers(mc);
        if (ticks % 2 == 0 || lines.isEmpty()) update(mc);
    }

    private static boolean isSensor(BlockState s) {
        return s.is(Blocks.SCULK_SENSOR) || s.is(Blocks.CALIBRATED_SCULK_SENSOR);
    }

    /* Сканирование растянуто по тикам: за тик обрабатывается не больше 4 столбцов чанков.
       Секции без сенсоров и крикунов пропускаются по палитре, не перебирая блоки. */
    private void scanStep(Minecraft mc) {
        if (scanPos >= scanQueue.size()) {
            if (!scanQueue.isEmpty()) {
                sensors.clear();
                sensors.addAll(sensorsNext);
                shriekers.clear();
                shriekers.addAll(shriekersNext);
                scanGen++;
            }
            sensorsNext.clear();
            shriekersNext.clear();
            scanQueue.clear();
            scanPos = 0;
            BlockPos p = mc.player.blockPosition();
            scanYMin = p.getY() - 30;
            scanYMax = p.getY() + 30;
            for (int cx = (p.getX() - 30) >> 4; cx <= (p.getX() + 30) >> 4; cx++)
                for (int cz = (p.getZ() - 30) >> 4; cz <= (p.getZ() + 30) >> 4; cz++)
                    scanQueue.add(new int[] {cx, cz});
            return;
        }
        for (int n = 0; n < 4 && scanPos < scanQueue.size(); n++) {
            int[] c = scanQueue.get(scanPos++);
            scanColumn(mc, c[0], c[1]);
        }
    }

    private void scanColumn(Minecraft mc, int cx, int cz) {
        LevelChunk chunk = mc.level.getChunk(cx, cz);
        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            int baseY = mc.level.getSectionYFromSectionIndex(i) << 4;
            if (baseY + 15 < scanYMin || baseY > scanYMax) continue;
            LevelChunkSection section = chunk.getSection(i);
            if (!section.maybeHas(s -> isSensor(s) || s.is(Blocks.SCULK_SHRIEKER))) continue;
            for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++) {
                        BlockState s = section.getBlockState(x, y, z);
                        if (isSensor(s)) sensorsNext.add(new BlockPos((cx << 4) + x, baseY + y, (cz << 4) + z));
                        else if (s.is(Blocks.SCULK_SHRIEKER)) shriekersNext.add(new BlockPos((cx << 4) + x, baseY + y, (cz << 4) + z));
                    }
        }
    }

    /* ---------- Вибрации: путь шума и шерсть на пути ---------- */
    private interface Probe {
        boolean blocked(int x, int y, int z);
    }

    private static double lerp(double d, double a, double b) {
        return a + d * (b - a);
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    private static double frac(double v) {
        return v - Math.floor(v);
    }

    private static int sign(double v) {
        return v == 0 ? 0 : v > 0 ? 1 : -1;
    }

    /* Тот же обход блоков вдоль луча, что и в игре (BlockGetter.traverseBlocks): так можно пропустить один блок. */
    private static boolean rayBlocked(double fx, double fy, double fz, double tx, double ty, double tz, Probe probe) {
        if (fx == tx && fy == ty && fz == tz) return false;
        double ex = lerp(-1.0E-7, tx, fx), ey = lerp(-1.0E-7, ty, fy), ez = lerp(-1.0E-7, tz, fz);
        double sx = lerp(-1.0E-7, fx, tx), sy = lerp(-1.0E-7, fy, ty), sz = lerp(-1.0E-7, fz, tz);
        int x = floor(sx), y = floor(sy), z = floor(sz);
        if (probe.blocked(x, y, z)) return true;
        double dx = ex - sx, dy = ey - sy, dz = ez - sz;
        int stepX = sign(dx), stepY = sign(dy), stepZ = sign(dz);
        double tdx = stepX == 0 ? Double.MAX_VALUE : stepX / dx;
        double tdy = stepY == 0 ? Double.MAX_VALUE : stepY / dy;
        double tdz = stepZ == 0 ? Double.MAX_VALUE : stepZ / dz;
        double nx = tdx * (stepX > 0 ? 1.0 - frac(sx) : frac(sx));
        double ny = tdy * (stepY > 0 ? 1.0 - frac(sy) : frac(sy));
        double nz = tdz * (stepZ > 0 ? 1.0 - frac(sz) : frac(sz));
        while (nx <= 1.0 || ny <= 1.0 || nz <= 1.0) {
            if (nx < ny) {
                if (nx < nz) {
                    x += stepX;
                    nx += tdx;
                } else {
                    z += stepZ;
                    nz += tdz;
                }
            } else if (ny < nz) {
                y += stepY;
                ny += tdy;
            } else {
                z += stepZ;
                nz += tdz;
            }
            if (probe.blocked(x, y, z)) return true;
        }
        return false;
    }

    private static boolean occluded(Minecraft mc, BlockPos from, BlockPos to) {
        return occluded(mc, from, to, null);
    }

    /* Та же проверка шерсти на пути, что и в игре. ignore: блок, который вы сейчас ломаете: к моменту шума его уже не будет. */
    private static boolean occluded(Minecraft mc, BlockPos from, BlockPos to, BlockPos ignore) {
        Vec3 start = Vec3.atCenterOf(from), end = Vec3.atCenterOf(to);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (Direction d : Direction.values()) {
            Vec3 origin = start.relative(d, 1.0E-5);
            boolean blocked;
            if (ignore == null) {
                blocked = mc.level.isBlockInLine(new ClipBlockStateContext(origin, end,
                        st -> st.is(BlockTags.OCCLUDES_VIBRATION_SIGNALS))).getType() == HitResult.Type.BLOCK;
            } else {
                blocked = rayBlocked(origin.x, origin.y, origin.z, end.x, end.y, end.z,
                        (x, y, z) -> !(x == ignore.getX() && y == ignore.getY() && z == ignore.getZ())
                                && mc.level.getBlockState(cursor.set(x, y, z)).is(BlockTags.OCCLUDES_VIBRATION_SIGNALS));
            }
            if (!blocked) return false;
        }
        return true;
    }

    private static boolean linked(Minecraft mc, BlockPos sensor, BlockPos shrieker) {
        return linked(mc, sensor, shrieker, null);
    }

    private static boolean linked(Minecraft mc, BlockPos sensor, BlockPos shrieker, BlockPos ignore) {
        return sensor.distSqr(shrieker) <= 64 && mc.level.getBlockState(shrieker).is(Blocks.SCULK_SHRIEKER)
                && !occluded(mc, sensor, shrieker, ignore);
    }

    private static boolean canSummon(Minecraft mc, BlockPos shrieker) {
        BlockState s = mc.level.getBlockState(shrieker);
        return s.is(Blocks.SCULK_SHRIEKER) && s.getValue(SculkShriekerBlock.CAN_SUMMON);
    }

    /* true: действие в точке pos может дойти до крикуна или Вардена. */
    private boolean dangerous(Minecraft mc, BlockPos pos, boolean breaking) {
        for (Warden w : wardens) {
            if (!w.isRemoved() && w.blockPosition().distSqr(pos) <= 256 && !occluded(mc, pos, w.blockPosition())) return true;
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

    /* Цепочка от точки vein: шум дойдёт до сенсора, а сенсор достанет до крикуна, который может призвать Вардена.
       Всё считается от жилы, а не от шерсти; ignore (ломаемая шерсть) к этому моменту уже исчезнет. */
    private boolean chainFrom(Minecraft mc, BlockPos vein, BlockPos ignore) {
        for (BlockPos sensor : sensors) {
            BlockState s = mc.level.getBlockState(sensor);
            if (!isSensor(s)) continue;
            int r = s.is(Blocks.CALIBRATED_SCULK_SENSOR) ? 16 : 8;
            if (sensor.distSqr(vein) > r * r || occluded(mc, vein, sensor, ignore)) continue;
            for (BlockPos sh : shriekers) {
                if (canSummon(mc, sh) && linked(mc, sensor, sh, ignore)) return true;
            }
        }
        return false;
    }

    /* Жила отваливается (и шумит), только если грань на ломаемом блоке у неё последняя. */
    private static boolean hasOtherFace(BlockState vein, Direction attached) {
        for (Direction f : Direction.values()) {
            if (f != attached && MultifaceBlock.hasFace(vein, f)) return true;
        }
        return false;
    }

    /* Шерсть беззвучна, но прицепленная к ней жила отвалится вместе с ней. Смотрим все 6 сторон блока. */
    private boolean veinTrouble(Minecraft mc, BlockPos wool) {
        for (Direction d : Direction.values()) {
            BlockPos vein = wool.relative(d);
            BlockState n = mc.level.getBlockState(vein);
            if (!n.is(Blocks.SCULK_VEIN) || !MultifaceBlock.hasFace(n, d.getOpposite())) continue;
            if (hasOtherFace(n, d.getOpposite())) continue;
            if (chainFrom(mc, vein, wool)) return true;
        }
        return false;
    }

    private static Line icon(boolean danger) {
        return danger ? new Line("\u00a7l!", RED) : new Line("\u00a7l\u2714", GREEN);
    }

    /* Цель Вардена клиенту не передаётся: смотрим на уровень злости, позу и движение. */
    private void checkWardens(Minecraft mc) {
        int red = 0, yellow = 0, sonic = 0;
        wardens.clear();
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
            wardens.add(warden);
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

    private static boolean isShrieking(Minecraft mc, BlockPos p) {
        BlockState s = mc.level.getBlockState(p);
        return s.is(Blocks.SCULK_SHRIEKER) && s.getValue(SculkShriekerBlock.SHRIEKING);
    }

    /* Метка есть, пока крикун кричит (около 4,5 с), и ещё 2 секунды после крика. */
    private void updateMarkers(Minecraft mc) {
        if (!Config.shriekerMarker) {
            markers.clear();
            return;
        }
        for (BlockPos p : shriekers) {
            if (isShrieking(mc, p)) markers.putIfAbsent(p, HOLD_TICKS);
        }
        markers.entrySet().removeIf(e -> {
            BlockPos p = e.getKey();
            if (!mc.level.getBlockState(p).is(Blocks.SCULK_SHRIEKER)) return true;
            if (isShrieking(mc, p)) {
                e.setValue(HOLD_TICKS);
                return false;
            }
            e.setValue(e.getValue() - 2);
            return e.getValue() <= 0;
        });
    }

    private void update(Minecraft mc) {
        /* Пока первое сканирование не закончено, ничего не показываем: иначе ✔ мог бы оказаться ложным. */
        if (scanGen == 0) {
            lines = List.of();
            lastKey = null;
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            lines = List.of();
            lastKey = null;
            return;
        }
        BlockPos pos = hit.getBlockPos().immutable();
        BlockState state = mc.level.getBlockState(pos);
        ItemStack held = mc.player.getMainHandItem();
        boolean tool = held.is(ItemTags.PICKAXES) || held.is(ItemTags.AXES)
                || held.is(ItemTags.SHOVELS) || held.is(ItemTags.HOES) || held.is(Items.SHEARS);
        boolean chest = state.getBlock() instanceof ChestBlock || state.getBlock() instanceof EnderChestBlock;
        boolean attacking = (attackTicks > 0 && pos.equals(attacked))
                || (mc.screen == null && mc.options.keyAttack.isDown());

        /* Ничего не изменилось с прошлого раза: не пересчитываем (это и экономит FPS). */
        Key key = new Key(pos, state, held.getItem(), hit.getDirection(), attacking, scanGen, Config.rev);
        if (key.equals(lastKey)) return;
        lastKey = key;
        List<Line> out = new ArrayList<>();

        /* brk: ломание, use: открыть сундук или поставить блок. true значит опасно. */
        /* С инструментом в руке на сундуке показываем только «можно ли открыть». */
        Boolean brk = null, use = null;
        if ((attacking || (tool && !chest)) && state.getDestroySpeed(mc.level, pos) >= 0) {
            brk = state.is(BlockTags.DAMPENS_VIBRATIONS) ? Config.veinCheck && veinTrouble(mc, pos) : dangerous(mc, pos, true);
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
        if (markers.isEmpty() || mc.player == null || !mc.options.getCameraType().isFirstPerson()) return;
        Vec3 eye = mc.player.getEyePosition(pt);
        Vec3 f = mc.player.getViewVector(pt);
        Vec3 right = f.cross(new Vec3(0, 1, 0));
        double rl = right.length();
        if (rl < 1.0E-4) return;
        right = right.scale(1.0 / rl);
        Vec3 up = right.cross(f);
        double tan = Math.tan(Math.toRadians(mc.options.fov().get()) / 2.0);
        int w = g.guiWidth(), h = g.guiHeight();
        for (BlockPos p : markers.keySet()) {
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
