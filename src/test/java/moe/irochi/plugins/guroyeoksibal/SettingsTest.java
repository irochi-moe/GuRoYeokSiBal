package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class SettingsTest {

    private static GuRoYeokSiBal.Settings read(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        config.setDefaults(bundled());
        return GuRoYeokSiBal.Settings.read(config, Logger.getLogger("SettingsTest"));
    }

    private static YamlConfiguration bundled() {
        return YamlConfiguration.loadConfiguration(
            new InputStreamReader(SettingsTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)
        );
    }

    @Test
    void bundledConfigIsReadAsWritten() {
        GuRoYeokSiBal.Settings s = GuRoYeokSiBal.Settings.read(bundled(), Logger.getLogger("SettingsTest"));

        assertFalse(s.replace());
        assertEquals('*', s.replaceChar());
        assertTrue(s.notifyStaff());
        assertTrue(s.blockAllCaps());
        assertEquals(6, s.allCapsMinLetters());
        assertEquals(3, s.repeatThreshold());
        assertEquals(60, s.repeatWindowSeconds());
        assertEquals(List.of(), s.repeatCommands());
        assertTrue(s.filterCommands());
        assertTrue(s.targetCommandPrefixes().contains("/msg "));
        assertTrue(s.targetCommandPrefixes().contains("/w "));
        assertTrue(s.fullCommandPrefixes().contains("/town new "));
        assertTrue(s.cooldownEnabled());
        assertEquals(15, s.cooldownSeconds());
        assertEquals(Map.of("proplus", 3, "pro", 7), s.cooldownTiers());
    }

    @Test
    void repeatSettingsAreNormalized() throws Exception {
        GuRoYeokSiBal.Settings s = read(
            "repeat-threshold: 0\nrepeat-window-seconds: -5\nrepeat-commands: ['/ mute %player% 10m', ' ', 'kick %player%']\n"
        );
        assertEquals(1, s.repeatThreshold());
        assertEquals(1, s.repeatWindowSeconds());
        assertEquals(List.of("mute %player% 10m", "kick %player%"), s.repeatCommands());
    }

    @Test
    void repeatOffenseFiresAtThresholdInsideWindowThenStartsOver() {
        ArrayDeque<Long> times = new ArrayDeque<>();
        assertFalse(GuRoYeokSiBal.countOffense(times, 0, 60, 3));
        assertFalse(GuRoYeokSiBal.countOffense(times, 60, 60, 3)); // 정확히 window만큼 지난 기록은 아직 셈
        assertTrue(GuRoYeokSiBal.countOffense(times, 60, 60, 3));
        assertFalse(GuRoYeokSiBal.countOffense(times, 61, 60, 3)); // 닿으면 0부터 다시
        assertFalse(GuRoYeokSiBal.countOffense(times, 122, 60, 3)); // 61은 창 밖으로 밀려남
        assertFalse(GuRoYeokSiBal.countOffense(times, 123, 60, 3));
        assertTrue(GuRoYeokSiBal.countOffense(times, 124, 60, 3));
        assertTrue(GuRoYeokSiBal.countOffense(new ArrayDeque<>(), 0, 60, 1));
    }

    @Test
    void oddValuesAreNormalized() throws Exception {
        GuRoYeokSiBal.Settings s = read(
            "action: ' replace '\nreplace-char: '😀'\nblock-all-caps-min-letters: 0\n" +
                "commands-with-target: ['/ msg', '/', '']\ncommands-full: [' Town New ']\nchat-cooldown-tiers:\n  ' VIP ': 5\n  bypass: 1\n"
        );
        assertTrue(s.replace());
        assertEquals('*', s.replaceChar());
        assertEquals(1, s.allCapsMinLetters());
        assertEquals(List.of("/msg "), s.targetCommandPrefixes());
        assertEquals(List.of("/town new "), s.fullCommandPrefixes());
        assertEquals(Map.of("vip", 5), s.cooldownTiers());

        GuRoYeokSiBal.Settings invalid = read("action: nope\nreplace-char: ''\n");
        assertFalse(invalid.replace());
        assertEquals('*', invalid.replaceChar());
        assertEquals('#', read("replace-char: '##'\n").replaceChar());
    }

    // JavaPlugin.getConfig() falls back to the jar's config.yml; an unparsable user file leaves only that
    @Test
    void missingKeysUseTheBundledValues() {
        YamlConfiguration empty = new YamlConfiguration();
        empty.setDefaults(bundled());
        GuRoYeokSiBal.Settings s = GuRoYeokSiBal.Settings.read(empty, Logger.getLogger("SettingsTest"));
        assertTrue(s.blockAllCaps());
        assertEquals(6, s.allCapsMinLetters());
        assertTrue(s.targetCommandPrefixes().contains("/msg "));
    }
}
