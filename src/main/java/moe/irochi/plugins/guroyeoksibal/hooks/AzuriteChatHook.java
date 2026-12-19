package moe.irochi.plugins.guroyeoksibal.hooks;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.Plugin;

public class AzuriteChatHook implements ChatHook {

    private static final String[] SHORTCUT_CHAT_TYPES = { "TEAM", "ALLY", "OFFICER", "CO_LEADER" };

    private final Plugin azuritePlugin;
    private final Set<String> filteredChats;
    private final Set<String> cooldownChats;
    private final Logger logger;
    private final Method getUserManager;
    private final Method getTeamManager;
    private final Method getByUUID;
    private final Method getTeamChatSetting;
    private final Method getByPlayer;
    private final Map<Character, String> shortcuts = new HashMap<>();
    private final boolean respectsCancel;
    private final boolean resendsCancelledChat;
    private volatile boolean resolveFailureLogged;

    public AzuriteChatHook(Plugin azuritePlugin, Set<String> filteredChats, Set<String> cooldownChats, Logger logger) {
        this.azuritePlugin = azuritePlugin;
        this.filteredChats = filteredChats;
        this.cooldownChats = cooldownChats;
        this.logger = logger;

        try {
            Class<?> pluginClass = azuritePlugin.getClass();
            this.getUserManager = pluginClass.getMethod("getUserManager");
            this.getTeamManager = pluginClass.getMethod("getTeamManager");

            Class<?> userManagerClass = getUserManager.getReturnType();
            this.getByUUID = userManagerClass.getMethod("getByUUID", UUID.class);
            this.getTeamChatSetting = getByUUID.getReturnType().getMethod("getTeamChatSetting");

            Class<?> teamManagerClass = getTeamManager.getReturnType();
            this.getByPlayer = teamManagerClass.getMethod("getByPlayer", UUID.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Azurite API를 초기화하지 못했습니다.", e);
        }

        loadShortcuts();
        Method onChat = findOnChat(azuritePlugin.getClass().getClassLoader());
        respectsCancel = respectsCancel(onChat);
        resendsCancelledChat = resendsCancelledChat(onChat);
        logger.info(
            respectsCancel
                ? "Azurite가 모든 채팅의 취소를 따릅니다. public 외 채팅도 차단합니다."
                : "Azurite가 public 외 채팅의 취소를 무시합니다. public 외 채팅은 욕설만 가립니다."
        );
    }

    // 원본 Azurite는 public 외 채팅의 이벤트 취소를 무시함. 채팅 리스너가 ignoreCancelled인 빌드만 모든 채팅의 취소를 따름
    private static Method findOnChat(ClassLoader loader) {
        try {
            return findOnChat(Class.forName("me.keano.azurite.modules.listeners.type.ChatListener", false, loader));
        } catch (ReflectiveOperationException | LinkageError e) {
            // 확인하지 못하면 원본 Azurite로 취급
            return null;
        }
    }

    static Method findOnChat(Class<?> listener) {
        for (Method method : listener.getDeclaredMethods()) {
            if (
                method.getName().equals("onChat") &&
                method.getParameterCount() == 1 &&
                isChatEvent(method.getParameterTypes()[0]) &&
                method.isAnnotationPresent(EventHandler.class)
            ) return method;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static boolean isChatEvent(Class<?> type) {
        return type == AsyncChatEvent.class || type == AsyncPlayerChatEvent.class;
    }

    static boolean respectsCancel(Method onChat) {
        return onChat != null && onChat.getAnnotation(EventHandler.class).ignoreCancelled();
    }

    // Azurite는 채팅을 직접 보내고 이벤트를 취소함. AsyncPlayerChatEvent를 듣는 빌드는 우리 MONITOR가 그 취소를 보므로
    // 취소돼도 전달된 것으로 침. AsyncChatEvent를 듣고 취소를 따르는 빌드는 우리 MONITOR 뒤에 돌아서 취소 여부가 곧 전달 여부
    static boolean resendsCancelledChat(Method onChat) {
        return !(respectsCancel(onChat) && onChat.getParameterTypes()[0] == AsyncChatEvent.class);
    }

    public boolean respectsCancel() {
        return respectsCancel;
    }

    public boolean resendsCancelledChat() {
        return resendsCancelledChat;
    }

    @Override
    public Decision evaluate(Player player, String message) {
        String chatType = resolveChatType(player, message);
        String type = chatType == null ? null : chatType.toLowerCase(Locale.ROOT);
        return new Decision(
            ChatHook.matches(filteredChats, type),
            respectsCancel || chatType == null || "PUBLIC".equals(chatType),
            ChatHook.matches(cooldownChats, type),
            ChatHook.cooldownKey("azurite", type)
        );
    }

    private String resolveChatType(Player player, String message) {
        try {
            Object userManager = getUserManager.invoke(azuritePlugin);
            Object user = getByUUID.invoke(userManager, player.getUniqueId());
            if (user == null) return null;

            Object chatSetting = getTeamChatSetting.invoke(user);
            String chatType = chatSetting != null ? chatSetting.toString() : null;

            if (!message.isEmpty()) {
                Object teamManager = getTeamManager.invoke(azuritePlugin);
                Object playerTeam = getByPlayer.invoke(teamManager, player.getUniqueId());
                if (playerTeam != null) {
                    String shortcut = findShortcut(message);
                    if (shortcut != null) {
                        chatType = shortcut;
                    }
                } else if (isTeamOnlyChat(chatType)) {
                    chatType = "PUBLIC";
                }
            }

            return chatType;
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!resolveFailureLogged) {
                resolveFailureLogged = true;
                logger.warning("Azurite 채팅 종류 확인 실패, 해당 메시지들은 채팅 종류 미지정으로 처리됩니다: " + e);
            }
            return null;
        }
    }

    private static boolean isTeamOnlyChat(String chatType) {
        return Arrays.asList(SHORTCUT_CHAT_TYPES).contains(chatType);
    }

    private String findShortcut(String message) {
        return shortcuts.get(message.charAt(0));
    }

    private void loadShortcuts() {
        File configFile = new File(azuritePlugin.getDataFolder(), "config.yml");
        if (!configFile.exists()) return;

        YamlConfiguration config = YamlConfiguration.loadConfiguration(configFile);
        for (String chatType : SHORTCUT_CHAT_TYPES) {
            String shortcut = config.getString("CHAT_FORMAT." + chatType + "_CHAT.SHORTCUT", "");
            // Azurite는 메시지의 첫 글자만 SHORTCUT과 비교하므로 두 글자 이상인 SHORTCUT은 동작하지 않음.
            // 같은 SHORTCUT이 겹치면 Azurite처럼 뒤의 것이 이김
            if (shortcut.length() == 1) {
                String existing = shortcuts.put(shortcut.charAt(0), chatType);
                if (existing != null) {
                    logger.warning(
                        "Azurite SHORTCUT 중복: '" +
                            shortcut +
                            "' (" +
                            existing +
                            ", " +
                            chatType +
                            "), " +
                            chatType +
                            "으로 처리합니다."
                    );
                }
            }
        }
    }
}
