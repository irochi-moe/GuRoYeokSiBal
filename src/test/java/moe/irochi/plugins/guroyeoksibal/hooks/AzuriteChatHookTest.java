package moe.irochi.plugins.guroyeoksibal.hooks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.lang.reflect.Method;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.junit.jupiter.api.Test;

class AzuriteChatHookTest {

    static class Original {

        @EventHandler
        @SuppressWarnings("deprecation")
        public void onChat(AsyncPlayerChatEvent e) {}
    }

    static class LegacyFollowingCancel {

        public void onChat() {}

        @EventHandler
        public void onChat(org.bukkit.event.player.PlayerJoinEvent e) {}

        @EventHandler(ignoreCancelled = true)
        @SuppressWarnings("deprecation")
        public void onChat(AsyncPlayerChatEvent e) {}
    }

    static class Modern {

        @EventHandler(ignoreCancelled = true)
        public void onChat(AsyncChatEvent e) {}
    }

    @Test
    void onlyABuildThatFollowsCancelOnTheModernEventStopsCountingCancelledChatAsDelivered() {
        Method original = AzuriteChatHook.findOnChat(Original.class);
        assertFalse(AzuriteChatHook.respectsCancel(original));
        assertTrue(AzuriteChatHook.resendsCancelledChat(original));

        Method modern = AzuriteChatHook.findOnChat(Modern.class);
        assertTrue(AzuriteChatHook.respectsCancel(modern));
        assertFalse(AzuriteChatHook.resendsCancelledChat(modern));

        // 옛 이벤트를 듣는 빌드는 취소를 따라도 우리 MONITOR가 Azurite 자신의 취소를 봄
        Method legacy = AzuriteChatHook.findOnChat(LegacyFollowingCancel.class);
        assertTrue(AzuriteChatHook.respectsCancel(legacy));
        assertTrue(AzuriteChatHook.resendsCancelledChat(legacy));

        // ChatListener를 찾지 못하면 원본 Azurite로 취급
        assertFalse(AzuriteChatHook.respectsCancel(null));
        assertTrue(AzuriteChatHook.resendsCancelledChat(null));
    }
}
