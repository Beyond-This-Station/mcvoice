package com.mcvoice.client;

import com.mcvoice.VoiceConfig;
import com.mcvoice.audio.MicDevices;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;

/** In-game voice settings: microphone, phone bridge, distance attenuation, HUD. */
public final class VoiceSettingsScreen extends Screen {

    private final Screen parent;
    private final List<String> devices = new ArrayList<>();
    private int deviceIndex;
    private Button phoneButton;
    private int bottomY;

    public VoiceSettingsScreen(Screen parent) {
        super(Component.literal("语音设置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        VoiceConfig cfg = VoiceConfig.get();
        devices.clear();
        devices.add("");
        devices.addAll(MicDevices.list());
        deviceIndex = Math.max(0, devices.indexOf(cfg.micDevice));

        int colW = Math.min(168, Math.max(120, (this.width - 44) / 2));
        int left = this.width / 2 - colW - 6;
        int right = this.width / 2 + 6;
        int y0 = 26;
        int gap = 20;
        int h = 18;

        // ---------------- left: microphone
        addRenderableWidget(Button.builder(
                Component.literal("设备: " + shortName(devices.get(deviceIndex))), b -> {
                    deviceIndex = (deviceIndex + 1) % devices.size();
                    VoiceConfig.get().micDevice = devices.get(deviceIndex);
                    b.setMessage(Component.literal("设备: " + shortName(devices.get(deviceIndex))));
                    ClientVoice.restartCapture();
                }).bounds(left, y0, colW, h).build());

        addRenderableWidget(Button.builder(inputLabel(), b -> {
            boolean toPhone = !ClientVoice.isPhoneInput();
            ClientVoice.setPhoneInput(toPhone);
            b.setMessage(inputLabel());
        }).bounds(left, y0 + gap, colW, h).build());

        phoneButton = addRenderableWidget(Button.builder(Component.literal(phoneButtonLabel()), b -> {
            if (!ClientVoice.hasAdb()) {
                ClientVoice.downloadAdb();
            } else {
                ClientVoice.startPhoneMicBridge();
                ClientVoice.setPhoneInput(true);
            }
        }).bounds(left, y0 + gap * 2, colW, h).build());

        addRenderableWidget(new ValueSlider(left, y0 + gap * 3, colW, h, 0.25, 6.0, cfg.micGain, 2,
                "麦克风增益", "x", v -> VoiceConfig.get().micGain = v));

        addRenderableWidget(Button.builder(
                Component.literal("触发方式: " + (cfg.pushToTalk ? "按键说话" : "自动检测")), b -> {
                    VoiceConfig cfg2 = VoiceConfig.get();
                    cfg2.pushToTalk = !cfg2.pushToTalk;
                    b.setMessage(Component.literal("触发方式: " + (cfg2.pushToTalk ? "按键说话" : "自动检测")));
                    ClientVoice.applyConfig();
                }).bounds(left, y0 + gap * 4, colW, h).build());

        addRenderableWidget(new ValueSlider(left, y0 + gap * 5, colW, h, -70, -20, cfg.vadThresholdDb, 0,
                "静音阈值", " dB", v -> VoiceConfig.get().vadThresholdDb = v));

        addRenderableWidget(Button.builder(
                Component.literal("麦克风: " + (cfg.enabled ? "开" : "关")), b -> {
                    VoiceConfig cfg2 = VoiceConfig.get();
                    cfg2.enabled = !cfg2.enabled;
                    b.setMessage(Component.literal("麦克风: " + (cfg2.enabled ? "开" : "关")));
                    ClientVoice.applyConfig();
                }).bounds(left, y0 + gap * 6, colW, h).build());

        // ---------------- right: playback / distance
        addRenderableWidget(new ValueSlider(right, y0, colW, h, 0.0, 2.0, cfg.voiceVolume, 2,
                "总音量", "x", v -> {
                    VoiceConfig.get().voiceVolume = (float) v;
                    ClientVoice.applyConfig();
                }));

        addRenderableWidget(new ValueSlider(right, y0 + gap, colW, h, 4, 128, cfg.maxDistance, 0,
                "最大听距", " 格", v -> VoiceConfig.get().maxDistance = v));

        addRenderableWidget(new ValueSlider(right, y0 + gap * 2, colW, h, 0.5, 16, cfg.referenceDistance, 1,
                "全音量距离", " 格", v -> VoiceConfig.get().referenceDistance = v));

        addRenderableWidget(new ValueSlider(right, y0 + gap * 3, colW, h, 0.3, 4.0, cfg.falloff, 2,
                "衰减曲线", "", v -> VoiceConfig.get().falloff = v));

        addRenderableWidget(Button.builder(
                Component.literal("隔墙衰减: " + (cfg.occlusion ? "开" : "关")), b -> {
                    VoiceConfig cfg2 = VoiceConfig.get();
                    cfg2.occlusion = !cfg2.occlusion;
                    b.setMessage(Component.literal("隔墙衰减: " + (cfg2.occlusion ? "开" : "关")));
                }).bounds(right, y0 + gap * 4, colW, h).build());

        addRenderableWidget(Button.builder(
                Component.literal("说话列表: " + (cfg.showHud ? "开" : "关")), b -> {
                    VoiceConfig cfg2 = VoiceConfig.get();
                    cfg2.showHud = !cfg2.showHud;
                    b.setMessage(Component.literal("说话列表: " + (cfg2.showHud ? "开" : "关")));
                }).bounds(right, y0 + gap * 5, colW, h).build());

        addRenderableWidget(Button.builder(Component.literal("完成"), b -> this.onClose())
                .bounds(right, y0 + gap * 6, colW, h).build());

        bottomY = y0 + gap * 6 + h + 6;
    }

    private static Component inputLabel() {
        return Component.literal("输入: " + (ClientVoice.isPhoneInput() ? "手机(USB)" : "本机麦克风"));
    }

    private static String phoneButtonLabel() {
        if (ClientVoice.phoneMicUrl() != null) return "USB 转发: 已启动";
        if (!ClientVoice.hasAdb()) return "下载 adb (约 7MB)";
        return "启动手机麦克风";
    }

    private static String shortName(String name) {
        String full = name == null || name.isEmpty() ? "系统默认" : name;
        return full.length() > 20 ? full.substring(0, 19) + "…" : full;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

        if (phoneButton != null) {
            String label = phoneButtonLabel();
            if (!phoneButton.getMessage().getString().equals(label)) {
                phoneButton.setMessage(Component.literal(label));
            }
        }

        VoiceConfig cfg = VoiceConfig.get();
        int y = bottomY;

        String phoneLine;
        int phoneColor;
        String url = ClientVoice.phoneMicUrl();
        if (url == null) {
            phoneLine = "手机麦克风: 未启动（点上方按钮，插上数据线并打开 USB 调试）";
            phoneColor = 0xFF8899AA;
        } else if (ClientVoice.phoneMicStreaming()) {
            phoneLine = "手机在线 · " + url;
            phoneColor = 0xFF55DD88;
        } else {
            phoneLine = "手机服务已开 · 在手机 Chrome 打开 " + url;
            phoneColor = 0xFFFFCC55;
        }
        graphics.drawCenteredString(this.font, Component.literal(phoneLine), this.width / 2, y, phoneColor);

        // microphone level meter (-70..0 dBFS)
        double db = ClientVoice.localLevelDb();
        int meterW = Math.min(300, this.width - 60);
        int meterX = this.width / 2 - meterW / 2;
        int meterY = y + 24;
        double norm = Math.max(0.0, Math.min(1.0, (db + 70.0) / 70.0));
        int level = (int) (meterW * norm);
        graphics.fill(meterX - 1, meterY - 1, meterX + meterW + 1, meterY + 9, 0xC0000000);
        graphics.fill(meterX, meterY, meterX + level, meterY + 8, 0xFF44DD88);
        int threshold = (int) (meterW * Math.max(0.0, Math.min(1.0, (cfg.vadThresholdDb + 70.0) / 70.0)));
        graphics.fill(meterX + threshold, meterY - 2, meterX + threshold + 1, meterY + 10, 0xFFFFDD44);
        graphics.drawString(this.font, String.format("麦克风电平 %.0f dBFS", db), meterX, meterY - 12, 0xFFAAAAAA, false);

        String hint = String.format("距离衰减: %.0f 格内 100%%，%.0f 格外静音，曲线 %.2f",
                cfg.referenceDistance, cfg.maxDistance, cfg.falloff);
        if (this.height >= 260) {
            graphics.drawCenteredString(this.font, Component.literal(hint), this.width / 2, meterY + 16, 0xFF8899AA);
        }

        // ---- diagnostics: does the server relay voice, and are we actually sending?
        boolean serverOk = ClientVoice.serverHasVoice();
        long sent = ClientVoice.sentPackets();
        long ageMs = ClientVoice.lastSentAgeMs();
        String serverLine = "服务端语音通道: " + (serverOk ? "已连接 ✔" : "未连接 ✘（服务端也要放同一个 jar）");
        String sendLine;
        if (sent == 0) {
            sendLine = "已发送 0 包 —— 采集还没触发，试试说话或调低静音阈值";
        } else if (ageMs == Long.MAX_VALUE) {
            sendLine = "已发送 " + sent + " 包";
        } else {
            sendLine = String.format("已发送 %d 包 · 最近一次 %.1f 秒前", sent, ageMs / 1000.0);
        }
        sendLine = sendLine + String.format(" · 收包 %d · 断流 %d",
                ClientVoice.receivedPackets(), ClientVoice.playbackUnderruns());
        int y2 = meterY + 13;
        graphics.drawCenteredString(this.font, Component.literal(serverLine), this.width / 2, y2,
                serverOk ? 0xFF66DD88 : 0xFFFF7A7A);
        graphics.drawCenteredString(this.font, Component.literal(sendLine), this.width / 2, y2 + 11,
                sent > 0 ? 0xFF88BBDD : 0xFFFFAA66);
        for (var renderable : this.renderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        VoiceConfig.get().save();
        ClientVoice.applyConfig();
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    /** slider over a real value range, label shows the value */
    private static final class ValueSlider extends AbstractSliderButton {
        private double min;
        private double max;
        private int decimals;
        private String label;
        private String suffix;
        private DoubleConsumer setter;

        ValueSlider(int x, int y, int width, int height, double min, double max, double value, int decimals,
                    String label, String suffix, DoubleConsumer setter) {
            super(x, y, width, height, Component.empty(), (value - min) / Math.max(1e-6, max - min));
            this.min = min;
            this.max = max;
            this.decimals = decimals;
            this.label = label;
            this.suffix = suffix;
            this.setter = setter;
            this.updateMessage();
        }

        private double actual() {
            return min + (max - min) * this.value;
        }

        @Override
        protected void updateMessage() {
            if (label == null) {
                setMessage(Component.empty());
                return;
            }
            setMessage(Component.literal(label + ": " + String.format("%." + decimals + "f", actual()) + suffix));
        }

        @Override
        protected void applyValue() {
            if (setter != null) {
                setter.accept(actual());
            }
        }
    }
}
