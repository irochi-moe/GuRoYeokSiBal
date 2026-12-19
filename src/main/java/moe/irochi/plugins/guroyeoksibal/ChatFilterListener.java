package moe.irochi.plugins.guroyeoksibal;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import moe.irochi.plugins.guroyeoksibal.api.ChatBlockedEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

public class ChatFilterListener implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    // Paper는 legacy 이벤트 결과를 같은 스레드의 AsyncChatEvent로 넘기므로, 같은 메시지의 재검사 방지
    // 누구의 채팅이었는지 기억해, legacy 이벤트만 따로 불린 뒤 남은 값이 다른 플레이어의 검사를 건너뛰게 하지 않음
    private static final ThreadLocal<UUID> LEGACY_HANDLED = new ThreadLocal<>();

    private final GuRoYeokSiBal plugin;

    public ChatFilterListener(GuRoYeokSiBal plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    @SuppressWarnings("deprecation")
    public void onChat(AsyncPlayerChatEvent event) {
        if (!plugin.isAzuriteHooked()) filterLegacyChat(event);
    }

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation")
    public void onLegacyChat(AsyncPlayerChatEvent event) {
        if (plugin.isAzuriteHooked()) filterLegacyChat(event);
    }

    @SuppressWarnings("deprecation")
    private void filterLegacyChat(AsyncPlayerChatEvent event) {
        // CMI는 자체 처리 채팅(채팅방/스태프/거리제한)을 같은 LOWEST에서 먼저 취소하므로 취소돼도 검사
        if (event.isCancelled() && !plugin.isCMIHooked()) return;
        if (processChat(event.getPlayer(), event.getMessage(), event::setMessage)) {
            event.setCancelled(true);
        }
    }

    // 원본 Azurite와 CMI 훅 경로는 취소 후 자체 발송이 정상 전달이므로 취소돼도 커밋
    @EventHandler(priority = EventPriority.MONITOR)
    @SuppressWarnings("deprecation")
    public void onChatMonitor(AsyncPlayerChatEvent event) {
        LEGACY_HANDLED.set(event.getPlayer().getUniqueId());
        plugin.commitCooldown(event.getPlayer(), plugin.resendsCancelledChat() || !event.isCancelled());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onModernChat(AsyncChatEvent event) {
        if (event.getPlayer().getUniqueId().equals(LEGACY_HANDLED.get())) return;
        String original = LEGACY.serialize(event.message());
        if (processChat(event.getPlayer(), original, msg -> event.message(LEGACY.deserialize(msg)))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onModernChatMonitor(AsyncChatEvent event) {
        boolean handled = event.getPlayer().getUniqueId().equals(LEGACY_HANDLED.get());
        LEGACY_HANDLED.remove();
        if (handled) return;
        plugin.commitCooldown(event.getPlayer(), !event.isCancelled());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!plugin.settings().filterCommands()) return;

        Player player = event.getPlayer();
        if (player.hasPermission(GuRoYeokSiBal.PERM_BYPASS)) return;

        ParsedCommand parsed = parseCommand(event.getMessage());
        // 대문자 검사는 채팅에만: 대문자 팀/마을 이름은 막지 않음
        if (
            parsed != null &&
            evaluate(player, parsed.message(), false, false, msg -> event.setMessage(parsed.prefix() + msg))
        ) {
            event.setCancelled(true);
        }
    }

    private boolean processChat(Player player, String original, Consumer<String> replacer) {
        GuRoYeokSiBal.ChatDecision decision = plugin.evaluateChat(player, original);
        long remaining = plugin.checkCooldown(player, decision.cooldownKey());
        if (remaining > 0 && decision.cancellable()) {
            player.sendMessage(plugin.getCooldownMessage(player, remaining));
            fireBlocked(player, original, ChatBlockedEvent.Reason.COOLDOWN);
            plugin.clearTownyDirectedChat(player);
            return true;
        }
        if (player.hasPermission(GuRoYeokSiBal.PERM_BYPASS) || !decision.filter()) return false;
        if (!evaluate(player, original, !decision.cancellable(), decision.cancellable(), replacer)) return false;
        plugin.abortCooldown();
        plugin.clearTownyDirectedChat(player);
        return true;
    }

    // true면 차단. 욕설을 가렸으면 가린 메시지를 replacer에 넘김
    private boolean evaluate(
        Player player,
        String message,
        boolean replaceOnly,
        boolean checkCaps,
        Consumer<String> replacer
    ) {
        GuRoYeokSiBal.Settings settings = plugin.settings();
        MessageFilter.Patterns patterns = plugin.getActiveMatcher();
        boolean replaceMode = replaceOnly || settings.replace();
        MessageFilter.Result result =
            patterns == null ? null : MessageFilter.filter(message, patterns, replaceMode, settings.replaceChar());
        if (result != null) plugin.recordOffense(player);

        if (result != null && result.replacement() == null) {
            player.sendMessage(plugin.getBlockMessage(player));
            notifyStaff(player, message, plugin.describePattern(result.matchedPattern()));
            fireBlocked(player, message, ChatBlockedEvent.Reason.PROFANITY);
            return true;
        }
        if (checkCaps && settings.blockAllCaps() && MessageFilter.isAllCaps(message, settings.allCapsMinLetters())) {
            player.sendMessage(plugin.getCapsBlockMessage(player));
            notifyStaff(player, message, "ALL CAPS");
            fireBlocked(player, message, ChatBlockedEvent.Reason.ALL_CAPS);
            return true;
        }
        if (result != null) {
            notifyStaff(player, message, plugin.describePattern(result.matchedPattern()));
            replacer.accept(result.replacement());
        }
        return false;
    }

    private ParsedCommand parseCommand(String raw) {
        int offset = 0;
        String matchRaw = raw;
        int firstSpace = raw.indexOf(' ');
        int colon = raw.indexOf(':');
        if (colon > 1 && (firstSpace < 0 || colon < firstSpace)) {
            matchRaw = "/" + raw.substring(colon + 1);
            offset = colon;
        }
        String lower = matchRaw.toLowerCase(Locale.ROOT);

        for (String prefix : plugin.settings().targetCommandPrefixes()) {
            if (!lower.startsWith(prefix)) continue;

            int targetStart = skipSpaces(matchRaw, prefix.length());
            int spaceIdx = matchRaw.indexOf(' ', targetStart);
            if (spaceIdx < 0) break;
            int msgStart = skipSpaces(matchRaw, spaceIdx + 1);
            if (msgStart >= matchRaw.length()) break;
            return new ParsedCommand(raw.substring(0, msgStart + offset), raw.substring(msgStart + offset));
        }

        for (String prefix : plugin.settings().fullCommandPrefixes()) {
            if (lower.startsWith(prefix)) {
                int msgStart = skipSpaces(matchRaw, prefix.length());
                if (msgStart >= matchRaw.length()) {
                    return null;
                }
                return new ParsedCommand(raw.substring(0, msgStart + offset), raw.substring(msgStart + offset));
            }
        }

        return null;
    }

    private static int skipSpaces(String s, int from) {
        int i = from;
        while (i < s.length() && s.charAt(i) == ' ') i++;
        return i;
    }

    private void fireBlocked(Player player, String message, ChatBlockedEvent.Reason reason) {
        plugin
            .getServer()
            .getPluginManager()
            .callEvent(new ChatBlockedEvent(!Bukkit.isPrimaryThread(), player, message, reason));
    }

    private void notifyStaff(Player offender, String originalMessage, String detail) {
        plugin.getLogger().warning("[탐지] " + offender.getName() + ": " + originalMessage + " (" + detail + ")");
        if (!plugin.settings().notifyStaff()) return;

        String offenderName = offender.getName();
        plugin
            .getServer()
            .getGlobalRegionScheduler()
            .run(plugin, task -> {
                for (Player staff : plugin.getServer().getOnlinePlayers()) {
                    if (staff.hasPermission(GuRoYeokSiBal.PERM_NOTIFY)) {
                        staff.sendMessage(plugin.getNotifyMessage(staff, offenderName, originalMessage));
                    }
                }
            });
    }

    private record ParsedCommand(String prefix, String message) {}
}
