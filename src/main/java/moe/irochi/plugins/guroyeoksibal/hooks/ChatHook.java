package moe.irochi.plugins.guroyeoksibal.hooks;

import java.util.Set;
import org.bukkit.entity.Player;

public interface ChatHook {
    // cancellable=false: 연동 플러그인이 이벤트 취소를 무시해 REPLACE 검열만 가능
    record Decision(boolean filter, boolean cancellable, boolean cooldownApplies, String cooldownKey) {}

    Decision evaluate(Player player, String message);

    // "*"는 채팅 종류를 알 수 없는(null) 메시지까지 포함
    static boolean matches(Set<String> configured, String type) {
        return configured.contains("*") || (type != null && configured.contains(type));
    }

    static String cooldownKey(String plugin, String type) {
        return plugin + ":" + (type == null ? "default" : type);
    }
}
