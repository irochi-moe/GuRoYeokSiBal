package moe.irochi.plugins.guroyeoksibal;

import com.Zrips.CMI.CMI;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import moe.irochi.plugins.guroyeoksibal.hooks.AzuriteChatHook;
import moe.irochi.plugins.guroyeoksibal.hooks.CMIChatHook;
import moe.irochi.plugins.guroyeoksibal.hooks.ChatHook;
import moe.irochi.plugins.guroyeoksibal.hooks.EssentialsChatHook;
import moe.irochi.plugins.guroyeoksibal.hooks.TownyChatHook;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bstats.bukkit.Metrics;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class GuRoYeokSiBal extends JavaPlugin {

    public static final String PERM_BYPASS = "irochi.guroyeoksibal.bypass";
    public static final String PERM_NOTIFY = "irochi.guroyeoksibal.notify";
    public static final String PERM_COOLDOWN_BYPASS = "irochi.guroyeoksibal.cooldown.bypass";
    public static final String PERM_COOLDOWN_TIER_PREFIX = "irochi.guroyeoksibal.cooldown.";

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record PatternSource(String word, String file) {}

    private record WordData(MessageFilter.Patterns matcher, int wordCount, Map<String, PatternSource> patterns) {
        private static final WordData EMPTY = new WordData(
            new MessageFilter.Patterns(AhoCorasick.build(Set.of()), Set.of(), AhoCorasick.build(Set.of())),
            0,
            Map.of()
        );
    }

    // 채팅마다 읽는 설정. 리로드 때 통째로 바꿔 끼우므로 채팅 스레드가 반쯤 바뀐 설정을 읽지 않음
    record Settings(
        boolean replace,
        char replaceChar,
        boolean notifyStaff,
        boolean blockAllCaps,
        int allCapsMinLetters,
        int repeatThreshold,
        int repeatWindowSeconds,
        List<String> repeatCommands,
        boolean filterCommands,
        List<String> targetCommandPrefixes,
        List<String> fullCommandPrefixes,
        boolean cooldownEnabled,
        int cooldownSeconds,
        Map<String, Integer> cooldownTiers
    ) {
        // 값이 없거나 형식이 틀리면 jar의 config.yml 값을 씀 (getConfig()의 defaults)
        static Settings read(ConfigurationSection config, Logger logger) {
            String action = config.getString("action").trim();
            boolean replace = action.equalsIgnoreCase("REPLACE");
            if (!replace && !action.equalsIgnoreCase("BLOCK")) {
                logger.warning(
                    "action 값이 올바르지 않습니다: '" + action + "', BLOCK으로 동작합니다. (BLOCK 또는 REPLACE)"
                );
            }
            String replaceText = config.getString("replace-char");
            char replaceChar =
                replaceText.isEmpty() || Character.isSurrogate(replaceText.charAt(0)) ? '*' : replaceText.charAt(0);
            if (replaceText.length() != 1 || replaceText.charAt(0) != replaceChar) {
                logger.warning(
                    "replace-char는 1글자만 사용할 수 있습니다: '" +
                        replaceText +
                        "', '" +
                        replaceChar +
                        "'로 동작합니다."
                );
            }

            int cooldownSeconds = config.getInt("chat-cooldown-seconds");
            Map<String, Integer> tiers = new LinkedHashMap<>();
            ConfigurationSection section = config.getConfigurationSection("chat-cooldown-tiers");
            if (section != null) {
                for (String name : section.getKeys(false)) {
                    String tier = name.trim().toLowerCase(Locale.ROOT);
                    if (tier.isEmpty()) continue;
                    if (tier.equals("bypass")) {
                        logger.warning("chat-cooldown-tiers의 'bypass'는 쿨타임 우회 권한과 겹치므로 무시합니다.");
                        continue;
                    }
                    tiers.put(tier, section.getInt(name, 0));
                }
            }
            tiers.forEach((tier, seconds) -> {
                if (cooldownSeconds > 0 && seconds > cooldownSeconds) {
                    logger.warning(
                        "chat-cooldown-tiers." +
                            tier +
                            "(" +
                            seconds +
                            ")가 chat-cooldown-seconds(" +
                            cooldownSeconds +
                            ")보다 깁니다. 설정을 확인하세요."
                    );
                }
            });

            return new Settings(
                replace,
                replaceChar,
                config.getBoolean("notify-staff"),
                config.getBoolean("block-all-caps"),
                Math.max(1, config.getInt("block-all-caps-min-letters")),
                Math.max(1, config.getInt("repeat-threshold")),
                Math.max(1, config.getInt("repeat-window-seconds")),
                config
                    .getStringList("repeat-commands")
                    .stream()
                    .map(cmd -> cmd.trim().replaceFirst("^/", "").trim())
                    .filter(cmd -> !cmd.isEmpty())
                    .toList(),
                config.getBoolean("filter-commands"),
                commandPrefixes(config.getStringList("commands-with-target")),
                commandPrefixes(config.getStringList("commands-full")),
                config.getBoolean("chat-cooldown-enabled"),
                cooldownSeconds,
                Map.copyOf(tiers)
            );
        }

        private static List<String> commandPrefixes(List<String> commands) {
            return commands
                .stream()
                .map(cmd -> cmd.trim().replaceFirst("^/", "").trim().toLowerCase(Locale.ROOT))
                .filter(cmd -> !cmd.isEmpty())
                .map(cmd -> "/" + cmd + " ")
                .toList();
        }
    }

    private volatile WordData wordData = WordData.EMPTY;
    private volatile Settings settings;
    private volatile TownyChatHook townyChatHook;
    private volatile AzuriteChatHook azuriteChatHook;
    private volatile CMIChatHook cmiChatHook;
    private volatile List<ChatHook> chatHooks = List.of();
    private LanguageManager languageManager;
    private Logger logger;
    private final ConcurrentHashMap<UUID, Map<String, Long>> lastChat = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ArrayDeque<Long>> offenses = new ConcurrentHashMap<>();
    // 검사(LOWEST)와 기록(MONITOR)은 한 이벤트 호출 안에서 같은 스레드로 일어남. 플레이어 단위로 두면
    // 같은 플레이어의 채팅 두 건(비동기 채팅 + TownyChat 단축 명령어의 메인 스레드 Player.chat)이 서로 덮어씀
    private final ThreadLocal<String> pendingCooldown = new ThreadLocal<>();
    private final AtomicLong lastCooldownSweep = new AtomicLong(System.nanoTime());

    @Override
    public void onEnable() {
        logger = getLogger();
        saveDefaultConfig();
        languageManager = new LanguageManager(this);
        loadAll(false);

        getServer().getPluginManager().registerEvents(new ChatFilterListener(this), this);

        AdminCommand handler = new AdminCommand(this);
        PluginCommand command = getCommand("guroyeoksibal");
        command.setExecutor(handler);
        command.setTabCompleter(handler);

        if (getConfig().getBoolean("bstats")) {
            new Metrics(this, 33411);
        }
    }

    public boolean isAzuriteHooked() {
        return azuriteChatHook != null;
    }

    public boolean isCMIHooked() {
        return cmiChatHook != null;
    }

    // 원본 Azurite와 CMI는 이벤트 취소가 정상 전달 경로(취소 후 자체 발송). 취소를 따르는 Azurite 빌드는 아님
    public boolean resendsCancelledChat() {
        AzuriteChatHook azurite = azuriteChatHook;
        return (azurite != null && azurite.resendsCancelledChat()) || cmiChatHook != null;
    }

    public void clearTownyDirectedChat(Player player) {
        TownyChatHook hook = townyChatHook;
        if (hook == null) return;
        // directedChat은 스레드 안전하지 않은 WeakHashMap. TownyChat이 넣는 스레드(플레이어 엔티티 스레드,
        // Paper에선 메인 스레드)에서 제거해야 Folia에서 두 스레드가 동시에 고치지 않음
        player.getScheduler().run(this, task -> hook.clearDirectedChat(player), null);
    }

    public record ChatDecision(boolean filter, boolean cancellable, String cooldownKey) {}

    public ChatDecision evaluateChat(Player player, String message) {
        if (message == null) message = "";
        List<ChatHook> hooks = chatHooks;
        boolean filter = true;
        boolean cancellable = true;
        boolean cooldownApplies = true;
        StringBuilder key = new StringBuilder();
        for (ChatHook hook : hooks) {
            ChatHook.Decision decision = hook.evaluate(player, message);
            filter = filter && decision.filter();
            cancellable = cancellable && decision.cancellable();
            cooldownApplies = cooldownApplies && decision.cooldownApplies();
            if (!key.isEmpty()) key.append('|');
            key.append(decision.cooldownKey());
        }
        String cooldownKey = !cooldownApplies ? null : hooks.isEmpty() ? "default" : key.toString();
        return new ChatDecision(filter, cancellable, cooldownKey);
    }

    // 외부 플러그인용 공개 API (시그니처 유지)
    public boolean shouldFilter(Player player, String message) {
        return evaluateChat(player, message).filter();
    }

    public long checkCooldown(Player player, String key) {
        UUID uuid = player.getUniqueId();
        pendingCooldown.remove();

        Settings s = settings;
        if (key == null || !s.cooldownEnabled() || player.hasPermission(PERM_COOLDOWN_BYPASS)) return 0;
        int seconds = s
            .cooldownTiers()
            .entrySet()
            .stream()
            .filter(tier -> player.hasPermission(PERM_COOLDOWN_TIER_PREFIX + tier.getKey()))
            .mapToInt(Map.Entry::getValue)
            .min()
            .orElse(s.cooldownSeconds());
        if (seconds <= 0) return 0;

        long now = System.nanoTime();
        sweepExpired(now, s);
        long cooldownNanos = seconds * 1_000_000_000L;
        Map<String, Long> channels = lastChat.get(uuid);
        Long lastTime = channels != null ? channels.get(key) : null;
        if (lastTime != null && now - lastTime < cooldownNanos) {
            return (cooldownNanos - (now - lastTime) + 999_999_999L) / 1_000_000_000L;
        }

        pendingCooldown.set(key);
        return 0;
    }

    // 욕설이 걸릴 때마다 호출. 변형을 바꿔 가며 뚫릴 때까지 시도하는 플레이어에게 repeat-commands를 실행
    public void recordOffense(Player player) {
        Settings s = settings;
        if (s.repeatCommands().isEmpty()) return;
        sweepExpired(System.nanoTime(), s);
        // threshold에 닿으면 기록을 지우므로 compute가 null을 돌려줌
        ArrayDeque<Long> pending = offenses.compute(player.getUniqueId(), (k, times) -> {
            if (times == null) times = new ArrayDeque<>();
            long windowNanos = s.repeatWindowSeconds() * 1_000_000_000L;
            return countOffense(times, System.nanoTime(), windowNanos, s.repeatThreshold()) ? null : times;
        });
        if (pending != null) return;
        String name = player.getName();
        getServer()
            .getGlobalRegionScheduler()
            .run(this, task -> {
                for (String command : s.repeatCommands()) {
                    try {
                        // false는 그런 명령어가 없다는 뜻. 명령어가 한 일의 성공 여부는 알 수 없음
                        if (
                            !getServer().dispatchCommand(
                                getServer().getConsoleSender(),
                                command.replace("%player%", name)
                            )
                        ) {
                            logger.warning("repeat-commands에 없는 명령어가 있습니다: '" + command + "'");
                        }
                    } catch (RuntimeException e) {
                        logger.warning("repeat-commands 실행 실패: '" + command + "': " + e);
                    }
                }
            });
    }

    // window 안에 threshold번째면 true를 돌려주고 기록을 비워 다시 0부터 셈
    static boolean countOffense(ArrayDeque<Long> times, long now, long windowNanos, int threshold) {
        times.removeIf(t -> now - t > windowNanos);
        times.add(now);
        if (times.size() < threshold) return false;
        times.clear();
        return true;
    }

    public void abortCooldown() {
        pendingCooldown.remove();
    }

    // MONITOR마다 호출해 대기 중인 쿨타임을 비움. 채팅이 실제로 전달됐을 때만 기록
    public void commitCooldown(Player player, boolean delivered) {
        String key = pendingCooldown.get();
        pendingCooldown.remove();
        if (key == null || !delivered) return;
        lastChat.compute(player.getUniqueId(), (k, channels) -> {
            if (channels == null) channels = new ConcurrentHashMap<>();
            channels.put(key, System.nanoTime());
            return channels;
        });
    }

    private void sweepExpired(long now, Settings s) {
        long last = lastCooldownSweep.get();
        if (now - last < 60L * 1_000_000_000L) return;
        if (!lastCooldownSweep.compareAndSet(last, now)) return;
        long windowNanos = s.repeatWindowSeconds() * 1_000_000_000L;
        for (UUID id : offenses.keySet()) {
            offenses.computeIfPresent(id, (k, times) -> {
                times.removeIf(t -> now - t > windowNanos);
                return times.isEmpty() ? null : times;
            });
        }
        int longest = s.cooldownTiers().values().stream().reduce(s.cooldownSeconds(), Math::max);
        long ttlNanos = Math.max(60, longest) * 1_000_000_000L;
        for (UUID id : lastChat.keySet()) {
            lastChat.computeIfPresent(id, (k, channels) -> {
                channels.values().removeIf(t -> now - t > ttlNanos);
                return channels.isEmpty() ? null : channels;
            });
        }
    }

    private String describeChannelList(List<String> channels) {
        if (channels.stream().anyMatch(c -> c.trim().equals("*"))) return "전체";
        if (channels.isEmpty()) return "없음";
        return String.join(", ", channels);
    }

    private String hookStatus(boolean isReload, String filterKey, String cooldownKey) {
        return (
            (isReload ? "갱신: " : "감지: ") +
            "필터: " +
            describeChannelList(getConfig().getStringList(filterKey)) +
            " | 쿨타임: " +
            describeChannelList(getConfig().getStringList(cooldownKey))
        );
    }

    private Set<String> getFilteredSet(String configKey) {
        return getConfig()
            .getStringList(configKey)
            .stream()
            .map(s -> s.trim().toLowerCase(Locale.ROOT))
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toSet());
    }

    private TownyChatHook initTownyChatHook(boolean isReload) {
        if (!getServer().getPluginManager().isPluginEnabled("TownyChat")) return null;
        logger.info("TownyChat " + hookStatus(isReload, "towny-filtered-channels", "towny-cooldown-channels"));
        return new TownyChatHook(
            getFilteredSet("towny-filtered-channels"),
            getFilteredSet("towny-cooldown-channels"),
            logger
        );
    }

    private AzuriteChatHook initAzuriteChatHook(boolean isReload) {
        Plugin azurite = getServer().getPluginManager().getPlugin("Azurite");
        if (azurite == null || !azurite.isEnabled()) return null;

        try {
            AzuriteChatHook hook = new AzuriteChatHook(
                azurite,
                getFilteredSet("azurite-filtered-chats"),
                getFilteredSet("azurite-cooldown-chats"),
                logger
            );
            logger.info("Azurite " + hookStatus(isReload, "azurite-filtered-chats", "azurite-cooldown-chats"));
            // 필터 대상은 기본값에 팀 채팅이 있고 훅이 이미 안내하므로, 쿨타임 설정만 경고
            if (
                !hook.respectsCancel() && !getFilteredSet("azurite-cooldown-chats").stream().allMatch("public"::equals)
            ) {
                logger.warning(
                    "azurite-cooldown-chats: 원본 Azurite에서는 public 외 채팅에 쿨타임이 적용되지 않습니다."
                );
            }
            return hook;
        } catch (RuntimeException e) {
            logger.warning("Azurite 연동 초기화 실패: " + e.getMessage());
            return null;
        }
    }

    private EssentialsChatHook initEssentialsChatHook(boolean isReload) {
        Plugin essentials = getServer().getPluginManager().getPlugin("Essentials");
        if (essentials == null || !getServer().getPluginManager().isPluginEnabled("EssentialsChat")) return null;

        EssentialsChatHook hook = new EssentialsChatHook(
            essentials,
            getFilteredSet("essentials-filtered-chats"),
            getFilteredSet("essentials-cooldown-chats")
        );
        logger.info(
            "EssentialsX Chat " +
                hookStatus(isReload, "essentials-filtered-chats", "essentials-cooldown-chats") +
                " | chat.radius: " +
                hook.getRadius()
        );
        return hook;
    }

    private CMIChatHook initCMIChatHook(boolean isReload) {
        Plugin cmi = getServer().getPluginManager().getPlugin("CMI");
        if (cmi == null || !cmi.isEnabled()) return null;

        if (!isCMIChatFormatEnabled()) {
            logger.info("CMI 감지: ModifyChatFormat이 꺼져 있어 연동하지 않습니다.");
            return null;
        }
        logger.info("CMI " + hookStatus(isReload, "cmi-filtered-chats", "cmi-cooldown-chats"));
        return new CMIChatHook(getFilteredSet("cmi-filtered-chats"), getFilteredSet("cmi-cooldown-chats"), logger);
    }

    private boolean isCMIChatFormatEnabled() {
        try {
            return CMI.getInstance().getChatManager().isModifyChatFormat();
        } catch (RuntimeException | LinkageError e) {
            logger.warning("CMI ModifyChatFormat 확인 실패, 켜진 것으로 보고 연동합니다: " + e);
            return true;
        }
    }

    private void loadBannedWords(boolean isReload) {
        File dataFolder = getDataFolder();

        File defaultCsv = new File(dataFolder, "default.csv");
        if (!defaultCsv.exists()) {
            saveResource("default.csv", false);
        }

        File[] csvFiles = dataFolder.listFiles(
            (dir, name) -> !name.startsWith(".") && name.toLowerCase(Locale.ROOT).endsWith(".csv")
        );

        if (csvFiles == null || csvFiles.length == 0) {
            logger.warning("CSV 파일을 찾을 수 없습니다: " + dataFolder.getPath());
            wordData = WordData.EMPTY;
            return;
        }

        Arrays.sort(csvFiles, Comparator.comparing(File::getName));

        Set<String> words = new HashSet<>();
        Set<String> allow = new HashSet<>();
        Map<String, PatternSource> patterns = new HashMap<>();
        Map<String, PatternSource> deduped = new HashMap<>();
        boolean anyFailure = false;

        for (File csvFile : csvFiles) {
            int fileCount = 0;
            int allowBefore = allow.size();
            try (
                BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(csvFile), StandardCharsets.UTF_8)
                )
            ) {
                String line;
                while ((line = reader.readLine()) != null) {
                    for (String word : MessageFilter.csvWords(line)) {
                        String allowPattern = MessageFilter.allowPattern(word);
                        if (allowPattern != null) {
                            if (!allowPattern.isEmpty()) allow.add(allowPattern);
                            continue;
                        }
                        if (words.add(word)) {
                            fileCount++;
                        }
                        PatternSource source = new PatternSource(word, csvFile.getName());
                        for (String pattern : MessageFilter.patternVariants(word)) {
                            patterns.putIfAbsent(pattern, source);
                        }
                        for (String pattern : MessageFilter.dedupedVariants(word)) {
                            deduped.putIfAbsent(pattern, source);
                        }
                    }
                }
                logger.info(
                    csvFile.getName() +
                        "에서 " +
                        fileCount +
                        "개 단어, 예외 단어 " +
                        (allow.size() - allowBefore) +
                        "개 로드"
                );
            } catch (IOException e) {
                anyFailure = true;
                logger.severe(csvFile.getName() + " 로드 실패: " + e.getMessage());
            }
        }

        if (isReload && anyFailure) {
            logger.severe("CSV 로드에 실패하여 기존 금칙어 목록(" + wordData.wordCount() + "개)을 유지합니다.");
            return;
        }

        // 예전에는 "!"로 시작하는 단어도 금칙어였음. 같은 단어가 양쪽에 있으면 예외가 이겨서 통째로 통과하므로 알림
        for (String pattern : allow) {
            PatternSource source = patterns.get(pattern);
            if (source != null) {
                logger.warning(
                    "'" + source.word() + "'은(는) 금칙어이면서 예외 단어(!)라서 막지 않습니다. 한쪽을 지우세요."
                );
            }
        }

        deduped.keySet().removeAll(patterns.keySet());
        patterns.putAll(deduped);

        MessageFilter.Patterns matcher = new MessageFilter.Patterns(
            AhoCorasick.build(patterns.keySet()),
            Set.copyOf(deduped.keySet()),
            AhoCorasick.build(allow)
        );
        wordData = new WordData(matcher, words.size(), Map.copyOf(patterns));
        logger.info(
            (isReload ? "리로드 완료" : "준비 완료") + ", 단어 " + words.size() + "개, 예외 단어 " + allow.size() + "개"
        );
    }

    // Folia에서는 명령어가 여러 스레드에서 올 수 있어 리로드가 겹치지 않게 함
    public synchronized void reloadAll() {
        reloadConfig();
        loadAll(true);
    }

    private void loadAll(boolean isReload) {
        ConfigUpdater.sync(this);
        settings = Settings.read(getConfig(), logger);
        languageManager.load(getConfig().getString("fallback-language"));
        loadBannedWords(isReload);
        townyChatHook = initTownyChatHook(isReload);
        azuriteChatHook = initAzuriteChatHook(isReload);
        EssentialsChatHook essentialsChatHook = initEssentialsChatHook(isReload);
        cmiChatHook = initCMIChatHook(isReload);
        chatHooks = Stream.<ChatHook>of(townyChatHook, azuriteChatHook, essentialsChatHook, cmiChatHook)
            .filter(Objects::nonNull)
            .toList();
    }

    public MessageFilter.Patterns getActiveMatcher() {
        WordData data = wordData;
        return data.wordCount() == 0 ? null : data.matcher();
    }

    public int getLoadedWordCount() {
        return wordData.wordCount();
    }

    public String describePattern(String pattern) {
        PatternSource src = wordData.patterns().get(pattern);
        return src != null ? "\"" + src.word() + "\" (" + src.file() + ")" : "\"" + pattern + "\" (unknown)";
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public Component getBlockMessage(Player player) {
        return languageManager.get(player, "block-message");
    }

    public Component getCapsBlockMessage(Player player) {
        return languageManager.get(player, "caps-block-message");
    }

    public Component getCooldownMessage(Player player, long remainingSeconds) {
        return languageManager.get(player, "cooldown-message", Map.of("seconds", String.valueOf(remainingSeconds)));
    }

    Settings settings() {
        return settings;
    }

    public Component getNotifyMessage(Player viewer, String playerName, String message) {
        return languageManager.get(
            viewer,
            "notify-format",
            Map.of(
                "player",
                MM.escapeTags(playerName),
                "message",
                MM.escapeTags(MessageFilter.stripLegacyCodes(message))
            )
        );
    }
}
