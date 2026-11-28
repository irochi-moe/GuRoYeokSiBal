package moe.irochi.plugins.guroyeoksibal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
        assertTrue(s.filterCommands());
        assertTrue(s.targetCommandPrefixes().contains("/msg "));
        assertTrue(s.fullCommandPrefixes().contains("/town new "));
        assertTrue(s.cooldownEnabled());
        assertEquals(15, s.cooldownSeconds());
        assertEquals(Map.of("proplus", 3, "pro", 7), s.cooldownTiers());
    }

    @Test
    void oddValuesAreNormalized() throws Exception {
        GuRoYeokSiBal.Settings s = read(
            "action: ' replace '\nreplace-char: '😀'\nblock-all-caps-min-letters: 0\n" +
                "commands-full: [' Town New ']\nchat-cooldown-tiers:\n  ' VIP ': 5\n  bypass: 1\n"
        );
        assertTrue(s.replace());
        assertEquals('*', s.replaceChar());
        assertEquals(1, s.allCapsMinLetters());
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
