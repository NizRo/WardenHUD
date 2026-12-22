package dev.deepdarkhud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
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
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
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
    private static final int CYAN = 0xFF55FFFF, ORANGE = 0xFFFFA52E, DIM_RED = 0xFFC04040, MAGENTA = 0xFFFF55FF;

    private record Line(String text, int color) {}

    /* ---------- Настройки (config/deepdarkhud.properties) ---------- */
    static final class Config {
        static boolean enabled = true;
        static boolean wardenIcons = true;
        static boolean shriekerMarker = true;
        static boolean deafTimer = true;
        static boolean sensorInfo = true;
        static boolean spawnMarker = false;
        static boolean shriekCounter = true;
        static boolean linkShrieker = true;
        static boolean linkSensor = true;
        static int linkStyle = 1; /* 0 = метки, 1 = рамка */
        static int linkSeconds = 4;
        static int wardenVolume = 100; /* проценты */
        static String language = "ru";
        /* Растёт при каждом сохранении: по нему сбрасывается кэш подсказок. */
        static int rev;

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("deepdarkhud.properties");
        }

        private static boolean bool(Properties p, String key, boolean def) {
            return Boolean.parseBoolean(p.getProperty(key, String.valueOf(def)));
        }

        private static int num(Properties p, String key, int def, int min, int max) {
            try {
                return Math.max(min, Math.min(max, Integer.parseInt(p.getProperty(key, String.valueOf(def)).trim())));
            } catch (NumberFormatException e) {
                return def;
            }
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
                enabled = bool(p, "enabled", true);
                wardenIcons = bool(p, "wardenIcons", true);
                shriekerMarker = bool(p, "shriekerMarker", true);
                deafTimer = bool(p, "deafTimer", true);
                sensorInfo = bool(p, "sensorInfo", true);
                spawnMarker = bool(p, "spawnMarker", false);
                shriekCounter = bool(p, "shriekCounter", true);
                linkShrieker = bool(p, "linkShrieker", true);
                linkSensor = bool(p, "linkSensor", true);
                linkStyle = num(p, "linkStyle", 1, 0, 1);
                linkSeconds = num(p, "linkSeconds", 4, 1, 10);
                wardenVolume = num(p, "wardenVolume", 100, 0, 200);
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
            p.setProperty("deafTimer", String.valueOf(deafTimer));
            p.setProperty("sensorInfo", String.valueOf(sensorInfo));
            p.setProperty("spawnMarker", String.valueOf(spawnMarker));
            p.setProperty("shriekCounter", String.valueOf(shriekCounter));
            p.setProperty("linkShrieker", String.valueOf(linkShrieker));
            p.setProperty("linkSensor", String.valueOf(linkSensor));
            p.setProperty("linkStyle", String.valueOf(linkStyle));
            p.setProperty("linkSeconds", String.valueOf(linkSeconds));
            p.setProperty("wardenVolume", String.valueOf(wardenVolume));
            p.setProperty("language", language);
            try (Writer w = Files.newBufferedWriter(file())) {
                p.store(w, "Deep Dark HUD");
            } catch (IOException e) {
                /* Не страшно: настройки просто не сохранятся. */
            }
        }
    }

    /* Множитель громкости звуков Вардена: его читает миксин AbstractSoundInstanceMixin. */
    public static float wardenVolume() {
        return Config.wardenVolume / 100.0F;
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
        private static final int PAGES = 3;
        private final Screen parent;
        private final int page;
        private boolean listening;

        public SettingsScreen(Screen parent) {
            this(parent, 0);
        }

        public SettingsScreen(Screen parent, int page) {
            super(Component.literal("Deep Dark HUD"));
            this.parent = parent;
            this.page = page;
        }

        private static Component state(String key, boolean on) {
            return Component.literal(Lang.t(key) + ": " + Lang.t(on ? "on" : "off"));
        }

        private int top() {
            return Math.max(26, this.height / 6 - 8);
        }

        private void toggle(int row, String key, BooleanSupplier get, Consumer<Boolean> set) {
            addRenderableWidget(Button.builder(state(key, get.getAsBoolean()), b -> {
                set.accept(!get.getAsBoolean());
                Config.save();
                b.setMessage(state(key, get.getAsBoolean()));
            }).bounds(this.width / 2 - 100, top() + row * 22, 200, 20).build());
        }

        /* Кнопка, которая по нажатию переходит к следующему значению. */
        private void cycle(int row, Supplier<String> label, Runnable next) {
            addRenderableWidget(Button.builder(Component.literal(label.get()), b -> {
                next.run();
                Config.save();
                b.setMessage(Component.literal(label.get()));
            }).bounds(this.width / 2 - 100, top() + row * 22, 200, 20).build());
        }

        private static int next(int value, int[] options) {
            for (int i = 0; i < options.length; i++) {
                if (options[i] == value) return options[(i + 1) % options.length];
            }
            return options[0];
        }

        private Component keyLabel() {
            String key = listening ? "> " + Lang.t("key_press") + " <" : toggleKey.getTranslatedKeyMessage().getString();
            return Component.literal(Lang.t("opt_key") + ": " + key);
        }

        @Override
        protected void init() {
            switch (page) {
                case 0 -> {
                    toggle(0, "opt_mod", () -> Config.enabled, v -> Config.enabled = v);
                    addRenderableWidget(Button.builder(
                            Component.literal(Lang.t("opt_lang") + ": " + Lang.t("lang_name")), b -> {
                                Config.language = "ru".equals(Config.language) ? "en" : "ru";
                                Config.save();
                                Minecraft.getInstance().setScreen(new SettingsScreen(parent, page));
                            }).bounds(this.width / 2 - 100, top() + 22, 200, 20).build());
                    addRenderableWidget(Button.builder(keyLabel(), b -> {
                        listening = !listening;
                        b.setMessage(keyLabel());
                    }).bounds(this.width / 2 - 100, top() + 44, 200, 20).build());
                    toggle(3, "opt_sensor", () -> Config.sensorInfo, v -> Config.sensorInfo = v);
                }
                case 1 -> {
                    toggle(0, "opt_warden", () -> Config.wardenIcons, v -> Config.wardenIcons = v);
                    toggle(1, "opt_shrieker", () -> Config.shriekerMarker, v -> Config.shriekerMarker = v);
                    toggle(2, "opt_deaf", () -> Config.deafTimer, v -> Config.deafTimer = v);
                    toggle(3, "opt_counter", () -> Config.shriekCounter, v -> Config.shriekCounter = v);
                    toggle(4, "opt_spawn", () -> Config.spawnMarker, v -> Config.spawnMarker = v);
                    cycle(5, () -> Lang.t("opt_volume") + ": " + Config.wardenVolume + "%",
                            () -> Config.wardenVolume = next(Config.wardenVolume, new int[] {0, 25, 50, 75, 100, 150, 200}));
                }
                default -> {
                    toggle(0, "opt_link_sh", () -> Config.linkShrieker, v -> Config.linkShrieker = v);
                    toggle(1, "opt_link_se", () -> Config.linkSensor, v -> Config.linkSensor = v);
                    cycle(2, () -> Lang.t("opt_style") + ": " + Lang.t("style_" + Config.linkStyle),
                            () -> Config.linkStyle = (Config.linkStyle + 1) % 2);
                    cycle(3, () -> Lang.t("opt_seconds") + ": " + Config.linkSeconds + " " + Lang.t("sec"),
                            () -> Config.linkSeconds = next(Config.linkSeconds, new int[] {1, 2, 3, 4, 5, 6, 8, 10}));
                }
            }
            int ny = top() + 6 * 22 + 4;
            addRenderableWidget(Button.builder(Component.literal("<"),
                    b -> Minecraft.getInstance().setScreen(new SettingsScreen(parent, (page + PAGES - 1) % PAGES)))
                    .bounds(this.width / 2 - 100, ny, 30, 20).build());
            addRenderableWidget(Button.builder(Component.literal(">"),
                    b -> Minecraft.getInstance().setScreen(new SettingsScreen(parent, (page + 1) % PAGES)))
                    .bounds(this.width / 2 + 70, ny, 30, 20).build());
            addRenderableWidget(Button.builder(Component.literal(Lang.t("done")), b -> onClose())
                    .bounds(this.width / 2 - 100, ny + 26, 200, 20).build());
        }

        /* Привязка клавиши прямо в окне настроек: нажали кнопку, потом нужную клавишу. */
        @Override
        public boolean keyPressed(KeyEvent event) {
            if (listening) {
                listening = false;
                int k = event.key();
                if (k != GLFW.GLFW_KEY_ESCAPE) {
                    boolean clear = k == GLFW.GLFW_KEY_BACKSPACE || k == GLFW.GLFW_KEY_DELETE;
                    toggleKey.setKey(clear ? InputConstants.UNKNOWN : InputConstants.Type.KEYSYM.getOrCreate(k));
                    KeyMapping.resetMapping();
                    Minecraft.getInstance().options.save();
                }
                Minecraft.getInstance().setScreen(new SettingsScreen(parent, page));
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.render(g, mouseX, mouseY, partialTick);
            Minecraft mc = Minecraft.getInstance();
            String title = "Deep Dark HUD";
            g.drawString(mc.font, title, (this.width - mc.font.width(title)) / 2, top() - 14, 0xFFFFFFFF);
            String pageText = Lang.t("page") + " " + (page + 1) + "/" + PAGES;
            g.drawString(mc.font, pageText, (this.width - mc.font.width(pageText)) / 2, top() + 6 * 22 + 10, 0xFFBBBBBB);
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
    private static final int SHRIEK_TICKS = 90; /* столько длится крик (SHRIEKING), в это время крикун глух */
    private static final int EMERGE_TICKS = 134; /* столько Варден выбирается из земли */

    /* Опубликованные результаты сканирования и буферы, которые заполняются понемногу, по несколько столбцов чанков за тик. */
    private final List<BlockPos> sensors = new ArrayList<>();
    private final List<BlockPos> shriekers = new ArrayList<>();
    private final List<BlockPos> sensorsNext = new ArrayList<>();
    private final List<BlockPos> shriekersNext = new ArrayList<>();
    private final List<int[]> scanQueue = new ArrayList<>();
    private int scanPos, scanYMin, scanYMax;
    private int scanGen; /* 0 = первое сканирование ещё не закончено, показывать нечего */

    /* Состояние каждого крикуна: кричит ли, когда начал, сколько ещё держать метку. */
    private static final class Shriek {
        long start = -1; /* игровое время начала крика, если мы видели его начало */
        long endedAt = -1000; /* когда крик закончился */
        boolean seenIdle; /* видели ли мы этого крикуна молчащим */
        boolean active; /* кричит прямо сейчас */
        int hold; /* сколько тиков ещё держать метку после крика */
    }

    private final Map<BlockPos, Shriek> shrieks = new HashMap<>();
    private int shriekGen, activeShriekers;
    private long gameTime;
    private BlockPos lookedShrieker;

    /* Уровень тревоги игрока. Игра его не передаёт, поэтому выводим по звукам, которыми крикун отвечает после крика. */
    private int warnLevel = -1; /* -1 = неизвестно */
    private long warnAt;
    private long spawnEnd = -1; /* когда появится Варден, если следующий крик последний */
    private boolean soundHooked;

    /* Связи: что подсвечиваем после наведения на крикуна или сенсор. */
    private record Link(BlockPos pos, int color) {}

    private final List<Link> linkBlocks = new ArrayList<>();
    private BlockPos linkSource;
    private int linkGen;
    private long linkUntil;

    private final List<Warden> wardens = new ArrayList<>(); /* Вардены в 64 блоках, обновляется раз в 5 тиков */
    private List<Line> lines = List.of();
    private record Key(BlockPos pos, BlockState state, Item item, Direction face, boolean attacking,
                       int gen, int shriekGen, int bucket, int rev) {}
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
        shrieks.clear();
        activeShriekers = 0;
        lookedShrieker = null;
        linkBlocks.clear();
        linkSource = null;
        linkUntil = 0;
        spawnEnd = -1;
        ticks = 0;
    }

    private void stop() {
        if (!running) return;
        running = false;
        reset();
    }

    private void tick(Minecraft mc) {
        if (!soundHooked && mc.getSoundManager() != null) {
            soundHooked = true;
            mc.getSoundManager().addListener((sound, soundSet, range) -> onSound(sound));
        }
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
            warnLevel = -1;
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
        gameTime = mc.level.getGameTime();

        if (ticks % 5 == 0) checkWardens(mc);
        if (attackTicks > 0) attackTicks--;
        scanStep(mc);
        updateShriekers(mc);
        ticks++;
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
    /* Та же проверка шерсти на пути, что и в игре. */
    private static boolean occluded(Minecraft mc, BlockPos from, BlockPos to) {
        Vec3 start = Vec3.atCenterOf(from), end = Vec3.atCenterOf(to);
        for (Direction d : Direction.values()) {
            if (mc.level.isBlockInLine(new ClipBlockStateContext(start.relative(d, 1.0E-5), end,
                    st -> st.is(BlockTags.OCCLUDES_VIBRATION_SIGNALS))).getType() != HitResult.Type.BLOCK) return false;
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

    /* Крикун глух, пока кричит: он не примет вибрацию, если крик не кончится раньше, чем шум дойдёт до сенсора
       (travel тиков, примерно по тику на блок). Запас в 6 тиков на задержку сети и погрешность. */
    private boolean deaf(BlockPos shrieker, int travel) {
        if (!Config.deafTimer) return false;
        Shriek sh = shrieks.get(shrieker);
        return sh != null && sh.active && sh.start >= 0 && SHRIEK_TICKS - (gameTime - sh.start) > travel + 6;
    }

    /* true: действие в точке pos может дойти до крикуна или Вардена. */
    private boolean dangerous(Minecraft mc, BlockPos pos, boolean breaking) {
        for (Warden w : wardens) {
            if (!w.isRemoved() && w.blockPosition().distSqr(pos) <= 256 && !occluded(mc, pos, w.blockPosition())) return true;
        }
        for (BlockPos sensor : sensors) {
            BlockState s = mc.level.getBlockState(sensor);
            if (!isSensor(s) || (breaking && sensor.equals(pos))) continue;
            double dist2 = sensor.distSqr(pos);
            int r = s.is(Blocks.CALIBRATED_SCULK_SENSOR) ? 16 : 8;
            if (dist2 > r * r || occluded(mc, pos, sensor)) continue;
            int travel = (int) Math.sqrt(dist2);
            for (BlockPos sh : shriekers) {
                /* Ломаемый крикун сам уже никого не позовёт: считаем только остальных. */
                if (breaking && sh.equals(pos)) continue;
                if (deaf(sh, travel)) continue;
                if (linked(mc, sensor, sh)) return true;
            }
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
            /* Только что вылез из земли: крикуны его призвали, уровень тревоги сброшен. */
            if (warden.hasPose(Pose.EMERGING) && warden.tickCount < 60) {
                warnLevel = 0;
                warnAt = gameTime;
            }
            int anger = warden.getClientAngerLevel();
            if (anger >= 80) {
                red++;
                /* Звуковой удар: 15 блоков по горизонтали и 20 по вертикали, бьёт сквозь стены. */
                double dx = mc.player.getX() - warden.getX(), dz = mc.player.getZ() - warden.getZ();
                if (dx * dx + dz * dz < 225.0 && Math.abs(mc.player.getY() - warden.getY()) < 20.0) sonic++;
            } else if (anger >= 40 || left > 0 || warden.hasPose(Pose.SNIFFING)) yellow++;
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

    /* Оценка уровня тревоги: раз в 10 минут без криков он падает на 1. -1, если неизвестно. */
    private int warnNow() {
        if (warnLevel < 0) return -1;
        return (int) Math.max(0, warnLevel - (gameTime - warnAt) / 12000);
    }

    /* Звук, которым крикун отвечает после крика, говорит об уровне тревоги: 1, 2 или 3. Играет в 10 блоках от крикуна. */
    private void onSound(SoundInstance sound) {
        if (!running || !Config.shriekCounter) return;
        int level = switch (sound.getIdentifier().getPath()) {
            case "entity.warden.nearby_close" -> 1;
            case "entity.warden.nearby_closer" -> 2;
            case "entity.warden.nearby_closest" -> 3;
            default -> 0;
        };
        if (level == 0) return;
        for (Map.Entry<BlockPos, Shriek> e : shrieks.entrySet()) {
            BlockPos p = e.getKey();
            Shriek sh = e.getValue();
            if (!sh.active && gameTime - sh.endedAt > 10) continue;
            if (Math.abs(sound.getX() - p.getX()) <= 10.5 && Math.abs(sound.getY() - p.getY()) <= 10.5
                    && Math.abs(sound.getZ() - p.getZ()) <= 10.5) {
                warnLevel = level;
                warnAt = gameTime;
                return;
            }
        }
    }

    /* Следим за каждым крикуном: кричит ли он, с какого момента, сколько держать метку после крика. */
    private void updateShriekers(Minecraft mc) {
        if (!Config.shriekerMarker && !Config.deafTimer && !Config.shriekCounter) {
            if (!shrieks.isEmpty()) {
                shrieks.clear();
                activeShriekers = 0;
                shriekGen++;
            }
            spawnEnd = -1;
            return;
        }
        int active = 0;
        long end = -1;
        boolean lastShriek = warnNow() == 3;
        for (BlockPos p : shriekers) {
            Shriek sh = shrieks.computeIfAbsent(p, k -> new Shriek());
            if (!mc.level.getBlockState(p).is(Blocks.SCULK_SHRIEKER)) {
                sh.active = false;
                sh.start = -1;
                sh.hold = 0;
                continue;
            }
            if (isShrieking(mc, p)) {
                if (!sh.active) {
                    sh.start = sh.seenIdle ? gameTime : -1;
                    shriekGen++;
                }
                sh.active = true;
                sh.hold = HOLD_TICKS;
                active++;
                /* Если до этого было 3 крика, этот четвёртый: Варден появится, когда он закончит кричать. */
                if (lastShriek && sh.start >= 0 && canSummon(mc, p)) end = Math.max(end, sh.start + SHRIEK_TICKS);
            } else {
                if (sh.active) {
                    sh.endedAt = gameTime;
                    shriekGen++;
                }
                sh.seenIdle = true;
                sh.active = false;
                sh.start = -1;
                if (sh.hold > 0) sh.hold--;
            }
        }
        shrieks.keySet().removeIf(k -> !shriekers.contains(k));
        activeShriekers = active;
        spawnEnd = end;
    }

    private void addLink(BlockPos pos, int color) {
        Link link = new Link(pos, color);
        if (linkBlocks.size() < 24 && !linkBlocks.contains(link)) linkBlocks.add(link);
    }

    /* Связи: сенсоры, которые будят этого крикуна (голубые), или крикуны этого сенсора (розовые),
       а также соседние сенсоры с крикуном, которые услышат шум рядом (оранжевые). */
    private void rebuildLinks(Minecraft mc, BlockPos src, boolean srcIsShrieker) {
        linkBlocks.clear();
        if (srcIsShrieker) {
            for (BlockPos s : sensors) {
                if (isSensor(mc.level.getBlockState(s)) && linked(mc, s, src)) addLink(s, CYAN);
            }
            return;
        }
        for (BlockPos h : shriekers) {
            if (linked(mc, src, h)) addLink(h, MAGENTA);
        }
        for (BlockPos other : neighborsWithShrieker(mc, src)) {
            addLink(other, ORANGE);
            for (BlockPos h : shriekers) {
                if (linked(mc, other, h)) addLink(h, MAGENTA);
            }
        }
    }

    /* Сенсоры не передают сигнал друг другу: каждый слышит шум сам. Поэтому ищем другие сенсоры с крикуном,
       до которых долетит шум рядом с этим сенсором (в двух блоках вокруг него). */
    private List<BlockPos> neighborsWithShrieker(Minecraft mc, BlockPos sensor) {
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos other : sensors) {
            if (other.equals(sensor)) continue;
            BlockState s = mc.level.getBlockState(other);
            if (!isSensor(s)) continue;
            int r = s.is(Blocks.CALIBRATED_SCULK_SENSOR) ? 16 : 8;
            if (other.distSqr(sensor) > (r + 3) * (r + 3)) continue;
            if (shriekers.stream().noneMatch(h -> linked(mc, other, h))) continue;
            if (hearsAround(mc, other, r, sensor)) found.add(other);
        }
        return found;
    }

    private static boolean hearsAround(Minecraft mc, BlockPos listener, int r, BlockPos center) {
        for (int dx = -2; dx <= 2; dx += 2) {
            for (int dz = -2; dz <= 2; dz += 2) {
                BlockPos p = center.offset(dx, 0, dz);
                if (listener.distSqr(p) <= r * r && !occluded(mc, p, listener)) return true;
            }
        }
        return false;
    }

    private void update(Minecraft mc) {
        /* Пока первое сканирование не закончено, ничего не показываем: иначе ✔ мог бы оказаться ложным. */
        if (scanGen == 0) {
            lines = List.of();
            lastKey = null;
            lookedShrieker = null;
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            lines = List.of();
            lastKey = null;
            lookedShrieker = null;
            return;
        }
        BlockPos pos = hit.getBlockPos().immutable();
        BlockState state = mc.level.getBlockState(pos);
        boolean shriekerTarget = state.is(Blocks.SCULK_SHRIEKER);
        boolean sensorTarget = isSensor(state);
        lookedShrieker = shriekerTarget ? pos : null;

        /* Пока вы смотрите на крикуна или сенсор, связи обновляются, а после взгляда в сторону показываются ещё N секунд. */
        if ((shriekerTarget && Config.linkShrieker) || (sensorTarget && Config.linkSensor)) {
            if (!pos.equals(linkSource) || linkGen != scanGen) {
                rebuildLinks(mc, pos, shriekerTarget);
                linkSource = pos;
                linkGen = scanGen;
            }
            linkUntil = gameTime + Config.linkSeconds * 20L;
        }

        ItemStack held = mc.player.getMainHandItem();
        boolean tool = held.is(ItemTags.PICKAXES) || held.is(ItemTags.AXES)
                || held.is(ItemTags.SHOVELS) || held.is(ItemTags.HOES) || held.is(Items.SHEARS);
        boolean chest = state.getBlock() instanceof ChestBlock || state.getBlock() instanceof EnderChestBlock;
        boolean attacking = (attackTicks > 0 && pos.equals(attacked))
                || (mc.screen == null && mc.options.keyAttack.isDown());

        /* Ничего не изменилось с прошлого раза: не пересчитываем (это и экономит FPS). */
        int bucket = activeShriekers > 0 ? (int) (gameTime / 2) : 0;
        Key key = new Key(pos, state, held.getItem(), hit.getDirection(), attacking, scanGen, shriekGen, bucket, Config.rev);
        if (key.equals(lastKey)) return;
        lastKey = key;
        List<Line> out = new ArrayList<>();

        /* brk: ломание, use: открыть сундук или поставить блок. true значит опасно. */
        Boolean brk = null, use = null;
        if (shriekerTarget) {
            /* Крикуна можно ломать, если это не разбудит другого: сломанный сам он уже не закричит.
               Пока природный крикун кричит (он глух), ломать его безопасно: после крика все крикуны рядом
               на время замолкают, поэтому на это время всегда ✔. */
            brk = Config.deafTimer && isShrieking(mc, pos) && canSummon(mc, pos) ? false : dangerous(mc, pos, true);
        } else if ((attacking || (tool && !chest)) && state.getDestroySpeed(mc.level, pos) >= 0) {
            brk = !state.is(BlockTags.DAMPENS_VIBRATIONS) && dangerous(mc, pos, true);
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
            if (sensorTarget) {
                int all = 0, summon = 0;
                for (BlockPos sh : shriekers) {
                    if (linked(mc, pos, sh)) {
                        all++;
                        if (canSummon(mc, sh)) summon++;
                    }
                }
                if (all > 0) {
                    out.add(new Line(String.format(Lang.t("sensor_linked"), all, summon), summon > 0 ? RED : YELLOW));
                } else if (!neighborsWithShrieker(mc, pos).isEmpty()) {
                    out.add(new Line(Lang.t("sensor_relay"), RED));
                } else {
                    out.add(new Line(Lang.t("sensor_free"), GREEN));
                }
            } else if (shriekerTarget) {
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

    /* «!» из прямоугольников: размер зависит от расстояния. */
    private static void drawBang(GuiGraphics g, int cx, int bottomY, int u, int color) {
        int barH = 3 * u, gap = u, total = barH + gap + u;
        int x = cx - u / 2, y = bottomY - total;
        g.fill(x - 1, y - 1, x + u + 1, y + barH + 1, 0xFF000000);
        g.fill(x - 1, y + barH + gap - 1, x + u + 1, y + total + 1, 0xFF000000);
        g.fill(x, y, x + u, y + barH, color);
        g.fill(x, y + barH + gap, x + u, y + total, color);
    }

    private static int bangSize(double dist) {
        return (int) Math.max(2, Math.min(5, Math.round(48 / Math.max(dist, 6))));
    }

    private record Cam(Vec3 eye, Vec3 f, Vec3 right, Vec3 up, double tan, int w, int h) {}

    private record Spot(int x, int y, double dist) {}

    /* Настоящая камера игры: работает и от первого, и от третьего лица. Из её углов считаем направление взгляда. */
    private static Cam camera(Minecraft mc, GuiGraphics g) {
        Camera cam = mc.gameRenderer.getMainCamera();
        if (cam == null) return null;
        double yaw = Math.toRadians(cam.yRot()), pitch = Math.toRadians(cam.xRot());
        Vec3 f = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        Vec3 right = f.cross(new Vec3(0, 1, 0));
        double rl = right.length();
        if (rl < 1.0E-4) return null;
        right = right.scale(1.0 / rl);
        double tan = Math.tan(Math.toRadians(mc.options.fov().get()) / 2.0);
        return new Cam(cam.position(), f, right, right.cross(f), tan, g.guiWidth(), g.guiHeight());
    }

    /* Точка мира на экране или null, если она за спиной или слишком далеко. */
    private static Spot project(Cam c, double x, double y, double z, double maxDist) {
        Vec3 d = new Vec3(x, y, z).subtract(c.eye());
        double depth = d.dot(c.f());
        double dist = d.length();
        if (depth < 0.5 || dist > maxDist) return null;
        int sx = (int) (c.w() / 2.0 + d.dot(c.right()) / depth * (c.h() / 2.0) / c.tan());
        int sy = (int) (c.h() / 2.0 - d.dot(c.up()) / depth * (c.h() / 2.0) / c.tan());
        return new Spot(sx, sy, dist);
    }

    /* Рамка вокруг блока на экране: границы по восьми углам блока. false, если блок слишком близко или огромный. */
    private static boolean drawFrame(GuiGraphics g, Cam cam, BlockPos p, int color) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < 8; i++) {
            Spot s = project(cam, p.getX() + (i & 1), p.getY() + ((i >> 1) & 1), p.getZ() + ((i >> 2) & 1), 96);
            if (s == null) return false;
            minX = Math.min(minX, s.x());
            maxX = Math.max(maxX, s.x());
            minY = Math.min(minY, s.y());
            maxY = Math.max(maxY, s.y());
        }
        if (maxX - minX > cam.w() * 2 || maxY - minY > cam.h() * 2) return false;
        g.fill(minX, minY, maxX + 1, minY + 1, color);
        g.fill(minX, maxY, maxX + 1, maxY + 1, color);
        g.fill(minX, minY, minX + 1, maxY + 1, color);
        g.fill(maxX, minY, maxX + 1, maxY + 1, color);
        return true;
    }

    private void drawLinks(GuiGraphics g, Cam cam) {
        if (linkBlocks.isEmpty() || gameTime >= linkUntil) return;
        for (Link link : linkBlocks) {
            BlockPos p = link.pos();
            if (Config.linkStyle == 1 && drawFrame(g, cam, p, link.color())) continue;
            Spot c = project(cam, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 96);
            if (c == null) continue;
            g.fill(c.x() - 4, c.y() - 4, c.x() + 5, c.y() + 5, 0xFF000000);
            g.fill(c.x() - 3, c.y() - 3, c.x() + 4, c.y() + 4, link.color());
        }
    }

    /* Метки в мире: «!» над кричащим крикуном (с таймером глухоты) и над Вардеником, который выбирается из земли. */
    private void drawMarkers(Minecraft mc, GuiGraphics g, Cam cam, float pt) {
        double now = mc.level.getGameTime() + pt;
        if (Config.shriekerMarker) {
            for (Map.Entry<BlockPos, Shriek> e : shrieks.entrySet()) {
                Shriek sh = e.getValue();
                if (!sh.active && sh.hold <= 0) continue;
                BlockPos p = e.getKey();
                Spot sp = project(cam, p.getX() + 0.5, p.getY() + 1.3, p.getZ() + 0.5, 48);
                if (sp == null) continue;
                drawBang(g, sp.x(), sp.y(), bangSize(sp.dist()), sh.active ? RED : DIM_RED);
                if (Config.deafTimer && sh.active && sh.start >= 0) {
                    drawSmall(g, mc, sp.x(), sp.y() + 2, String.format(Locale.ROOT, "%.1f", Math.max(0, SHRIEK_TICKS - (now - sh.start)) / 20.0));
                }
            }
        }
        if (Config.spawnMarker) {
            for (Warden w : wardens) {
                if (w.isRemoved() || !w.hasPose(Pose.EMERGING)) continue;
                Spot sp = project(cam, w.getX(), w.getY() + 3.4, w.getZ(), 64);
                if (sp == null) continue;
                drawBang(g, sp.x(), sp.y(), bangSize(sp.dist()), ORANGE);
                drawSmall(g, mc, sp.x(), sp.y() + 2, String.format(Locale.ROOT, "%.1f", Math.max(0, EMERGE_TICKS - (w.tickCount + pt)) / 20.0));
            }
        }
    }

    private static void drawSmall(GuiGraphics g, Minecraft mc, int cx, int y, String text) {
        int tw = mc.font.width(text);
        g.fill(cx - tw / 2 - 2, y, cx + tw / 2 + 3, y + 10, 0x90000000);
        g.drawString(mc.font, text, cx - tw / 2, y + 1, CYAN);
    }

    private void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null) return;
        if (toastTicks > 0) drawLine(g, mc, toast, GRAY, 24);
        if (!Config.enabled || !running) return;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        Cam cam = camera(mc, g);
        if (cam != null) {
            drawLinks(g, cam);
            drawMarkers(mc, g, cam, pt);
        }

        List<Line> shown = new ArrayList<>(lines.size() + 4);
        if (Config.wardenIcons) {
            if (wardenRed > 0) {
                shown.add(new Line(wardenText(wardenRed), RED));
                if (wardenSonic > 0) shown.add(new Line("\u00a7l! " + Lang.t("sonic_in")
                        + (wardenSonic > 1 ? " x" + wardenSonic : ""), RED));
            }
            if (wardenYellow > 0) shown.add(new Line(wardenText(wardenYellow), YELLOW));
        }
        /* Счётчик криков и таймер появления Вардена (оценка по звукам крикунов). */
        if (Config.shriekCounter) {
            int level = warnNow();
            if (level >= 1 && level <= 3) {
                shown.add(new Line(String.format(Lang.t("counter_left"), 4 - level), level == 3 ? RED : level == 2 ? YELLOW : GRAY));
            }
            if (spawnEnd >= 0) {
                double left = Math.max(0, spawnEnd - (mc.level.getGameTime() + pt)) / 20.0;
                shown.add(new Line("\u00a7l! " + String.format(Lang.t("spawn_in"), String.format(Locale.ROOT, "%.1f", left)), RED));
            }
        }
        shown.addAll(lines);
        /* Таймер глухоты крикуна, на которого вы смотрите. Он живой, поэтому рисуется не из кэша подсказок. */
        if (Config.deafTimer && lookedShrieker != null) {
            Shriek sh = shrieks.get(lookedShrieker);
            if (sh != null && sh.active && sh.start >= 0) {
                double left = Math.max(0, SHRIEK_TICKS - (mc.level.getGameTime() + pt - sh.start)) / 20.0;
                shown.add(new Line(String.format(Lang.t("deaf_left"), String.format(Locale.ROOT, "%.1f", left)), CYAN));
            }
        }
        int y = g.guiHeight() - 72 - (shown.size() - 1) * 11;
        for (Line line : shown) {
            drawLine(g, mc, line.text(), line.color(), y);
            y += 11;
        }
    }
}
