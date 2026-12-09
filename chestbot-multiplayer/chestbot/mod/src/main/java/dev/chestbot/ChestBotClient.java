package dev.chestbot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.ChestBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EntityType;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Клавиша G включает/выключает бота. Он ищет ближайший сундук, который не на кулдауне,
 * идёт к нему, открывает, забирает всё (Shift+клик) и идёт к следующему.
 * Над залутанными сундуками висит таймер до конца КД. Если все сундуки на КД, бот ждёт.
 * Кулдаун: config/chestbot.properties -> cooldown_seconds (по умолчанию 600).
 * Работает как в одиночном мире, так и на серверах.
 */
public class ChestBotClient implements ClientModInitializer {
    private enum State { OFF, SCAN, WALK, OPEN, LOOT }

    private static final int RADIUS_XZ = 40;
    private static final int RADIUS_Y = 20;
    private static final double LABEL_DISTANCE = 48.0;

    private KeyBinding toggleKey;
    private KeyBinding menuKey;
    private State state = State.OFF;

    /** КД: для каждого залутанного блока время (мс, System.currentTimeMillis()), когда он снова доступен. */
    private final Map<BlockPos, Long> readyAt = new HashMap<>();
    /** Блоки, над которыми рисуем таймер (одна подпись на сундук, без дублей для двойных). */
    private final Set<BlockPos> labels = new HashSet<>();
    /** Недостижимые или не открывшиеся сундуки: пропускаем до следующего включения бота. */
    private final Set<BlockPos> skipped = new HashSet<>();

    private BlockPos target;
    private List<BlockPos> path;
    private int idx, ticks, stuck, repaths, lootSlot, waitTicks, looted, lootTick;
    private Vec3d lastPos = Vec3d.ZERO;
    private float lastHealth;

    @Override
    public void onInitializeClient() {
        ChestBotConfig.load();
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.chestbot.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, "category.chestbot"));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.chestbot.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, "category.chestbot"));
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> renderTimers(MinecraftClient.getInstance(), ctx.matrixStack(), ctx.camera(), ctx.consumers()));
    }

    // ---------- таймеры над сундуками ----------

    private static String fmt(long ms) {
        long s = Math.max(0, (ms + 999) / 1000);
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private void renderTimers(MinecraftClient client, MatrixStack m, Camera cam, net.minecraft.client.render.VertexConsumerProvider consumers) {
        if (client.world == null || m == null || consumers == null || labels.isEmpty()) return;
        long now = System.currentTimeMillis();
        Vec3d cp = cam.getPos();
        TextRenderer tr = client.textRenderer;
        for (BlockPos pos : labels) {
            Long ready = readyAt.get(pos);
            if (ready == null || ready <= now) continue;
            if (Vec3d.ofCenter(pos).squaredDistanceTo(cp) > LABEL_DISTANCE * LABEL_DISTANCE) continue;
            String text = "КД " + fmt(ready - now);
            m.push();
            m.translate(pos.getX() + 0.5 - cp.x, pos.getY() + 1.4 - cp.y, pos.getZ() + 0.5 - cp.z);
            m.multiply(cam.getRotation());
            m.scale(-0.025f, -0.025f, 0.025f);
            Matrix4f mat = m.peek().getPositionMatrix();
            tr.draw(text, -tr.getWidth(text) / 2f, 0f, 0xFFFFFF55, false, mat, consumers,
                    TextRenderer.TextLayerType.NORMAL, 0x40000000, LightmapTextureManager.MAX_LIGHT_COORDINATE);
            m.pop();
        }
    }

    // ---------- основной цикл ----------

    private void onTick(MinecraftClient client) {
        while (menuKey.wasPressed()) {
            if (client.currentScreen == null) client.setScreen(new ChestBotConfigScreen());
        }
        while (toggleKey.wasPressed()) {
            if (state == State.OFF) start(client); else stop(client, "ChestBot: выключен");
        }
        if (client.world == null) {
            readyAt.clear();
            labels.clear();
            if (state != State.OFF) state = State.OFF;
            return;
        } else {
            long now = System.currentTimeMillis();
            readyAt.values().removeIf(t -> t <= now);
            labels.removeIf(p -> !readyAt.containsKey(p));
        }
        if (state == State.OFF) return;

        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null) { state = State.OFF; return; }

        // Безопасность: урон, мало здоровья, Варден рядом
        if (p.getHealth() < lastHealth - 0.01f || p.getHealth() < 8f) {
            stop(client, "ChestBot: стоп, получен урон или мало здоровья"); return;
        }
        lastHealth = p.getHealth();
        if (!client.world.getEntitiesByType(EntityType.WARDEN, p.getBoundingBox().expand(24), w -> true).isEmpty()) {
            stop(client, "ChestBot: стоп, рядом Варден!"); return;
        }

        switch (state) {
            case SCAN -> doScan(client, p);
            case WALK -> doWalk(client, p);
            case OPEN -> doOpen(client, p);
            case LOOT -> doLoot(client, p);
            default -> {}
        }
    }

    private void start(MinecraftClient client) {
        if (client.player == null || client.world == null) return;
        skipped.clear();
        waitTicks = 0;
        looted = 0;
        lastHealth = client.player.getHealth();
        state = State.SCAN;
        msg(client, "ChestBot: включён (G — выключить)");
    }

    private void stop(MinecraftClient client, String why) {
        state = State.OFF;
        releaseKeys(client);
        msg(client, why);
    }

    private void msg(MinecraftClient client, String s) {
        if (client.player != null) client.player.sendMessage(Text.literal(s), true);
    }

    private void releaseKeys(MinecraftClient client) {
        client.options.forwardKey.setPressed(false);
        client.options.jumpKey.setPressed(false);
    }

    // ---------- состояния ----------

    private void doScan(MinecraftClient client, ClientPlayerEntity p) {
        if (waitTicks > 0) { waitTicks--; return; }
        if (p.getInventory().getEmptySlot() == -1) { stop(client, "ChestBot: инвентарь полон"); return; }

        target = findNearest(client, p);
        if (target == null) {
            long now = System.currentTimeMillis();
            long soonest = Long.MAX_VALUE;
            for (long t : readyAt.values()) soonest = Math.min(soonest, t);
            if (soonest == Long.MAX_VALUE) { stop(client, "ChestBot: сундуки рядом закончились"); return; }
            msg(client, "ChestBot: жду КД, ближайший сундук через " + fmt(soonest - now));
            waitTicks = 20; // перепроверяем раз в секунду
            return;
        }
        path = PathFinder.find(client.world, p.getBlockPos(), Vec3d.ofCenter(target), 8000);
        if (path == null) { skipped.add(target); return; }
        idx = 0; stuck = 0; repaths = 0; lastPos = p.getPos();
        state = State.WALK;
    }

    private void doWalk(MinecraftClient client, ClientPlayerEntity p) {
        if (p.getEyePos().distanceTo(Vec3d.ofCenter(target)) < 3.8) {
            releaseKeys(client); ticks = 0; state = State.OPEN; return;
        }
        if (idx >= path.size()) { releaseKeys(client); skipped.add(target); state = State.SCAN; return; }

        // застряли?
        if (p.getPos().squaredDistanceTo(lastPos) < 0.0004) stuck++; else stuck = 0;
        lastPos = p.getPos();
        if (stuck > 40) {
            stuck = 0;
            if (++repaths > 2) { releaseKeys(client); skipped.add(target); state = State.SCAN; return; }
            path = PathFinder.find(client.world, p.getBlockPos(), Vec3d.ofCenter(target), 8000);
            if (path == null) { releaseKeys(client); skipped.add(target); state = State.SCAN; return; }
            idx = 0; return;
        }

        BlockPos next = path.get(idx);
        double dx = next.getX() + 0.5 - p.getX();
        double dz = next.getZ() + 0.5 - p.getZ();
        if (dx * dx + dz * dz < 0.15 && Math.abs(p.getY() - next.getY()) < 1.2) { idx++; return; }

        p.setYaw((float) (MathHelper.atan2(dz, dx) * 57.29577951308232) - 90f);
        p.setPitch(0f);
        client.options.forwardKey.setPressed(true);
        client.options.jumpKey.setPressed(
                (next.getY() > p.getBlockY() && p.isOnGround()) || (p.horizontalCollision && p.isOnGround()));
    }

    private void doOpen(MinecraftClient client, ClientPlayerEntity p) {
        releaseKeys(client);
        if (client.currentScreen instanceof GenericContainerScreen) { lootSlot = 0; lootTick = 0; state = State.LOOT; return; }
        // На серверах пинг может быть выше, поэтому даём чуть больше времени и повторяем клик при необходимости
        if (ticks == 1 || ticks == 20 || ticks == 40) {
            Vec3d c = Vec3d.ofCenter(target);
            Vec3d d = c.subtract(p.getEyePos());
            double h = Math.sqrt(d.x * d.x + d.z * d.z);
            p.setYaw((float) (MathHelper.atan2(d.z, d.x) * 57.29577951308232) - 90f);
            p.setPitch((float) -(MathHelper.atan2(d.y, h) * 57.29577951308232));
            client.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(c, Direction.UP, target, false));
        }
        if (++ticks > 60) { skipped.add(target); state = State.SCAN; } // не открылся (запривачен, закрыт сверху или лаг)
    }

    private void doLoot(MinecraftClient client, ClientPlayerEntity p) {
        if (!(client.currentScreen instanceof GenericContainerScreen s)) { skipped.add(target); state = State.SCAN; return; }
        // медленный режим: один слот раз в 4 тика
        if (!ChestBotConfig.fastLoot && (lootTick++ % 4 != 0)) return;
        GenericContainerScreenHandler h = s.getScreenHandler();
        int size = h.getRows() * 9;
        int perTick = ChestBotConfig.fastLoot ? 9 : 1;
        int n = 0;
        while (lootSlot < size && n < perTick) {
            if (h.getSlot(lootSlot).hasStack()) {
                client.interactionManager.clickSlot(h.syncId, lootSlot, 0, SlotActionType.QUICK_MOVE, p);
                n++;
            }
            lootSlot++;
        }
        if (lootSlot >= size) {
            p.closeHandledScreen();
            startCooldown(client, target);
            state = State.SCAN;
            looted++;
            if (ChestBotConfig.maxChests > 0 && looted >= ChestBotConfig.maxChests) {
                stop(client, "ChestBot: залутано сундуков: " + looted);
            }
        }
    }

    // ---------- вспомогательное ----------

    private boolean isContainer(Block b) { return b instanceof ChestBlock || b instanceof BarrelBlock; }

    private boolean available(BlockPos q, long now) {
        if (skipped.contains(q)) return false;
        Long r = readyAt.get(q);
        return r == null || r <= now;
    }

    private BlockPos findNearest(MinecraftClient client, ClientPlayerEntity p) {
        long now = System.currentTimeMillis();
        BlockPos c = p.getBlockPos();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos q : BlockPos.iterate(c.add(-RADIUS_XZ, -RADIUS_Y, -RADIUS_XZ), c.add(RADIUS_XZ, RADIUS_Y, RADIUS_XZ))) {
            if (!isContainer(client.world.getBlockState(q).getBlock())) continue;
            if (!available(q, now)) continue;
            double d = q.getSquaredDistance(c);
            if (d < bestD) { bestD = d; best = q.toImmutable(); }
        }
        return best;
    }

    /** Ставим КД на сундук и на соседнюю половину двойного сундука; таймер рисуем один. */
    private void startCooldown(MinecraftClient client, BlockPos pos) {
        long until = System.currentTimeMillis() + ChestBotConfig.cooldownSeconds * 1000L;
        readyAt.put(pos, until);
        labels.add(pos);
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos n = pos.offset(d);
            if (isContainer(client.world.getBlockState(n).getBlock())) readyAt.put(n.toImmutable(), until);
        }
    }
}
