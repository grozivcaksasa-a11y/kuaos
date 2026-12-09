package dev.chestbot;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Меню настроек, открывается на Right Shift. */
public class ChestBotConfigScreen extends Screen {
    private int maxY, cdY;

    public ChestBotConfigScreen() {
        super(Text.literal("ChestBot: настройки"));
    }

    private Text fastText() {
        return Text.literal("Быстрый лут: " + (ChestBotConfig.fastLoot ? "ВКЛ" : "ВЫКЛ"));
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height / 2 - 50;

        addDrawableChild(ButtonWidget.builder(fastText(), b -> {
            ChestBotConfig.fastLoot = !ChestBotConfig.fastLoot;
            b.setMessage(fastText());
        }).dimensions(cx - 100, y, 200, 20).build());

        y += 34;
        maxY = y;
        addDrawableChild(ButtonWidget.builder(Text.literal("-"), b ->
                ChestBotConfig.maxChests = Math.max(0, ChestBotConfig.maxChests - 1)).dimensions(cx - 100, y, 40, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("+"), b ->
                ChestBotConfig.maxChests++).dimensions(cx + 60, y, 40, 20).build());

        y += 30;
        cdY = y;
        addDrawableChild(ButtonWidget.builder(Text.literal("-30с"), b ->
                ChestBotConfig.cooldownSeconds = Math.max(10, ChestBotConfig.cooldownSeconds - 30)).dimensions(cx - 100, y, 40, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("+30с"), b ->
                ChestBotConfig.cooldownSeconds += 30).dimensions(cx + 60, y, 40, 20).build());

        y += 34;
        addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> this.close())
                .dimensions(cx - 100, y, 200, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int cx = this.width / 2;
        ctx.drawCenteredTextWithShadow(this.textRenderer, this.title, cx, this.height / 2 - 76, 0xFFFFFF);
        String lim = ChestBotConfig.maxChests == 0 ? "без лимита" : Integer.toString(ChestBotConfig.maxChests);
        ctx.drawCenteredTextWithShadow(this.textRenderer, Text.literal("Сундуков лутать: " + lim), cx, maxY + 6, 0xFFFFFF);
        int s = ChestBotConfig.cooldownSeconds;
        ctx.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal(String.format("КД сундука: %d:%02d", s / 60, s % 60)), cx, cdY + 6, 0xFFFFFF);
    }

    @Override
    public void close() {
        ChestBotConfig.save();
        super.close();
    }
}
