package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LanguageManagerTest {

    @Test
    void textInsideAValueIsNotSubstitutedAgain() {
        // message first: the order Map.of happens to use on most JVM starts
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("message", "hi {player}");
        placeholders.put("player", "Steve");
        assertEquals("Steve: hi {player}", LanguageManager.fill("{player}: {message}", placeholders));
    }

    @Test
    void unknownPlaceholdersAreLeftAlone() {
        assertEquals("{x} 3 $1\\", LanguageManager.fill("{x} {seconds} {s}", Map.of("seconds", "3", "s", "$1\\")));
    }
}
