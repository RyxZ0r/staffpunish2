package com.staffpunish;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PunishPlugin extends JavaPlugin implements Listener {

    enum Type { MAIN, WARN_REASON, WARN_LEVEL, MUTE_REASON, MUTE_TIME }

    static class Menu implements InventoryHolder {
        final Type type;
        final UUID target;
        final String reason;
        final Map<Integer, String> actions = new HashMap<>();
        Inventory inv;

        Menu(Type type, UUID target, String reason) {
            this.type = type;
            this.target = target;
            this.reason = reason;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    record Pending(UUID target, boolean warn) {}

    record MuteInfo(long until, String reason, String by) {}

    // palette
    private static final TextColor CYAN = TextColor.color(0x4DD0E1);
    private static final TextColor YELLOW = TextColor.color(0xFFD54F);
    private static final TextColor ORANGE = TextColor.color(0xFFAB40);
    private static final TextColor RED = TextColor.color(0xFF5252);
    private static final TextColor GREEN = TextColor.color(0x69F0AE);
    private static final TextColor GRAY = TextColor.color(0xB0BEC5);
    private static final TextColor WHITE = TextColor.color(0xFFFFFF);
    private static final TextColor DARKRED = TextColor.color(0xC62828);

    private static final String CUSTOM = "__custom__";
    private static final String BACK = "__back__";
    private static final String CLOSE = "__close__";

    private static final int HEAD_SLOT = 4;
    private static final int BOTTOM_SLOT = 40;
    private static final int SIZE = 45; // 5 rows

    private static final String SC_FROM = "abcdefghijklmnopqrstuvwxyz";
    private static final String SC_TO =
            "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D"
          + "\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21x\u028F\u1D22";

    private static final Material[] ICONS = {
            Material.PAPER, Material.COMMAND_BLOCK, Material.POPPY, Material.TNT,
            Material.OAK_SIGN, Material.BOOK, Material.CLOCK
    };

    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, MuteInfo> mutes = new ConcurrentHashMap<>();
    private File mutesFile;

    // ---------------------------------------------------------------- setup

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mutesFile = new File(getDataFolder(), "mutes.yml");
        loadMutes();
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void loadMutes() {
        if (!mutesFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(mutesFile);
        ConfigurationSection sec = y.getConfigurationSection("mutes");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            long until = sec.getLong(key + ".until");
            if (until > System.currentTimeMillis()) {
                mutes.put(UUID.fromString(key),
                        new MuteInfo(until, sec.getString(key + ".reason", "-"), sec.getString(key + ".by", "-")));
            }
        }
    }

    private void saveMutes() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, MuteInfo> en : mutes.entrySet()) {
            String p = "mutes." + en.getKey();
            y.set(p + ".until", en.getValue().until());
            y.set(p + ".reason", en.getValue().reason());
            y.set(p + ".by", en.getValue().by());
        }
        try {
            y.save(mutesFile);
        } catch (IOException ex) {
            getLogger().warning("Could not save mutes.yml: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("punish")) {
            if (!(sender instanceof Player staff)) {
                sender.sendMessage("Only players can use this command.");
                return true;
            }
            if (args.length < 1) {
                staff.sendMessage(txt("Usage: /punish <player>", RED));
                sfx(staff, Sound.ENTITY_VILLAGER_NO, 1.0f);
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                staff.sendMessage(txt("That player is not online.", RED));
                sfx(staff, Sound.ENTITY_VILLAGER_NO, 1.0f);
                return true;
            }
            if (target.getUniqueId().equals(staff.getUniqueId())) {
                staff.sendMessage(txt("You can't punish yourself.", RED));
                sfx(staff, Sound.ENTITY_VILLAGER_NO, 1.0f);
                return true;
            }
            sfx(staff, Sound.BLOCK_ENDER_CHEST_OPEN, 1.5f);
            openMain(staff, target.getUniqueId());
            return true;
        }

        if (cmd.getName().equalsIgnoreCase("unmute")) {
            if (args.length < 1) {
                sender.sendMessage(txt("Usage: /unmute <player>", RED));
                return true;
            }
            UUID id = Bukkit.getOfflinePlayer(args[0]).getUniqueId();
            if (mutes.remove(id) == null) {
                sender.sendMessage(txt("That player is not muted.", RED));
                return true;
            }
            saveMutes();
            Bukkit.broadcast(prefix()
                    .append(txt(args[0], WHITE))
                    .append(txt(" has been unmuted by ", GRAY))
                    .append(txt(sender.getName(), WHITE)));
            if (sender instanceof Player sp) sfx(sp, Sound.ENTITY_PLAYER_LEVELUP, 1.2f);
            return true;
        }
        return false;
    }

    // ----------------------------------------------------------------- menus
    // Layout (5 rows): row 0 = header (player head in the middle),
    // row 2 = main content (centered), row 4 = footer (back/close in the middle).

    private Menu newMenu(Type type, UUID target, String reason, String title, TextColor color) {
        Menu m = new Menu(type, target, reason);
        m.inv = Bukkit.createInventory(m, SIZE, Component.text(title, color));
        return m;
    }

    private String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "Unknown" : n;
    }

    private void openMain(Player staff, UUID target) {
        Menu m = newMenu(Type.MAIN, target, null, sc("punish") + " \u00bb " + nameOf(target), CYAN);
        m.inv.setItem(HEAD_SLOT, head(target, sc("choose a punishment")));

        List<ItemStack> its = new ArrayList<>();
        List<String> vals = new ArrayList<>();
        its.add(button(Material.BELL, "warn", YELLOW, "send a warning with", "a reason and severity"));
        vals.add("warn");
        its.add(button(Material.NOTE_BLOCK, "mute", RED, "block chat for", "a set amount of time"));
        vals.add("mute");
        placeRow(m, 2, its, vals);

        m.inv.setItem(BOTTOM_SLOT, closeItem());
        m.actions.put(BOTTOM_SLOT, CLOSE);
        decorate(m, Material.CYAN_STAINED_GLASS_PANE);
        staff.openInventory(m.inv);
    }

    private void openReasons(Player staff, UUID target, boolean warn) {
        List<String> reasons = getConfig().getStringList(warn ? "warn-reasons" : "mute-reasons");
        TextColor col = warn ? YELLOW : RED;
        Menu m = newMenu(warn ? Type.WARN_REASON : Type.MUTE_REASON, target, null,
                sc(warn ? "warn" : "mute") + " \u00bb " + sc("reason"), col);
        m.inv.setItem(HEAD_SLOT, head(target, sc("pick a reason")));

        List<ItemStack> its = new ArrayList<>();
        List<String> vals = new ArrayList<>();
        for (int i = 0; i < reasons.size() && i < 7; i++) {
            its.add(button(iconFor(reasons.get(i), i), reasons.get(i), col));
            vals.add(reasons.get(i));
        }
        placeRow(m, 1, its, vals);

        m.inv.setItem(31, button(Material.NAME_TAG, "custom reason", CYAN, "type your own reason in chat"));
        m.actions.put(31, CUSTOM);
        m.inv.setItem(BOTTOM_SLOT, backItem());
        m.actions.put(BOTTOM_SLOT, BACK);
        decorate(m, warn ? Material.YELLOW_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE);
        staff.openInventory(m.inv);
    }

    private void openLevels(Player staff, UUID target, String reason) {
        Menu m = newMenu(Type.WARN_LEVEL, target, reason, sc("warn") + " \u00bb " + sc("severity"), YELLOW);
        m.inv.setItem(HEAD_SLOT, head(target, sc("reason: ") + reason));

        List<ItemStack> its = new ArrayList<>();
        List<String> vals = new ArrayList<>();
        its.add(button(Material.LIME_CONCRETE, "low", GREEN, "a light caution"));
        vals.add("LOW");
        its.add(button(Material.ORANGE_CONCRETE, "medium", ORANGE, "a serious warning"));
        vals.add("MEDIUM");
        its.add(button(Material.RED_CONCRETE, "high", RED, "a final warning"));
        vals.add("HIGH");
        placeRow(m, 2, its, vals);

        m.inv.setItem(BOTTOM_SLOT, backItem());
        m.actions.put(BOTTOM_SLOT, BACK);
        decorate(m, Material.YELLOW_STAINED_GLASS_PANE);
        staff.openInventory(m.inv);
    }

    private void openTimes(Player staff, UUID target, String reason) {
        List<String> times = getConfig().getStringList("mute-durations");
        Menu m = newMenu(Type.MUTE_TIME, target, reason, sc("mute") + " \u00bb " + sc("duration"), RED);
        m.inv.setItem(HEAD_SLOT, head(target, sc("reason: ") + reason));

        List<ItemStack> its = new ArrayList<>();
        List<String> vals = new ArrayList<>();
        for (int i = 0; i < times.size() && i < 14; i++) {
            its.add(button(Material.CLOCK, label(times.get(i)), RED));
            vals.add(times.get(i));
        }
        placeGrid(m, its, vals);

        m.inv.setItem(BOTTOM_SLOT, backItem());
        m.actions.put(BOTTOM_SLOT, BACK);
        decorate(m, Material.RED_STAINED_GLASS_PANE);
        staff.openInventory(m.inv);
    }

    // ------------------------------------------------------------- placement

    /** Column offsets (0-8) that keep n items visually centered in one row. */
    private int[] cols(int n) {
        return switch (n) {
            case 1 -> new int[]{4};
            case 2 -> new int[]{3, 5};
            case 3 -> new int[]{2, 4, 6};
            case 4 -> new int[]{1, 3, 5, 7};
            case 5 -> new int[]{2, 3, 4, 5, 6};
            case 6 -> new int[]{1, 2, 3, 5, 6, 7};
            default -> new int[]{1, 2, 3, 4, 5, 6, 7};
        };
    }

    private void placeRow(Menu m, int row, List<ItemStack> its, List<String> vals) {
        int n = Math.min(its.size(), 7);
        if (n == 0) return;
        int[] c = cols(n);
        for (int i = 0; i < n; i++) {
            int slot = row * 9 + c[i];
            m.inv.setItem(slot, its.get(i));
            m.actions.put(slot, vals.get(i));
        }
    }

    /** One centered row when it fits, otherwise two balanced rows around the middle. */
    private void placeGrid(Menu m, List<ItemStack> its, List<String> vals) {
        int n = its.size();
        if (n <= 5 || n == 7) {
            placeRow(m, 2, its, vals);
            return;
        }
        int first = (n + 1) / 2;
        placeRow(m, 1, its.subList(0, first), vals.subList(0, first));
        placeRow(m, 3, its.subList(first, n), vals.subList(first, n));
    }

    // ------------------------------------------------------------ item utils

    private String sc(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            int i = SC_FROM.indexOf(Character.toLowerCase(ch));
            b.append(i >= 0 ? SC_TO.charAt(i) : ch);
        }
        return b.toString();
    }

    private Component nm(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private Component ln(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack make(Material mat, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(name);
        if (!lore.isEmpty()) meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack button(Material mat, String name, TextColor c, String... desc) {
        List<Component> lore = new ArrayList<>();
        for (String d : desc) lore.add(ln(sc(d), GRAY));
        if (desc.length > 0) lore.add(Component.empty());
        lore.add(ln("\u00bb " + sc("click to select"), c));
        return make(mat, nm(sc(name), c), lore);
    }

    private ItemStack backItem() {
        return make(Material.ARROW, nm(sc("back"), GRAY), List.of(ln("\u00bb " + sc("previous menu"), GRAY)));
    }

    private ItemStack closeItem() {
        return make(Material.BARRIER, nm(sc("close"), RED), List.of(ln("\u00bb " + sc("close this menu"), GRAY)));
    }

    private ItemStack head(UUID id, String info) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        meta.displayName(nm(nameOf(id), WHITE));
        meta.lore(List.of(ln(info, GRAY)));
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack pane(Material mat) {
        return make(mat, Component.text(" "), List.of());
    }

    /** Black background, accent colour on the top and bottom rows. */
    private void decorate(Menu m, Material accent) {
        for (int i = 0; i < SIZE; i++) {
            if (m.inv.getItem(i) != null) continue;
            boolean edge = i < 9 || i >= SIZE - 9;
            m.inv.setItem(i, pane(edge ? accent : Material.BLACK_STAINED_GLASS_PANE));
        }
    }

    private Material iconFor(String reason, int i) {
        String r = reason.toLowerCase();
        if (r.contains("spam")) return Material.PAPER;
        if (r.contains("hack") || r.contains("cheat")) return Material.COMMAND_BLOCK;
        if (r.contains("adult")) return Material.POPPY;
        if (r.contains("toxic") || r.contains("abus")) return Material.TNT;
        if (r.contains("advert")) return Material.OAK_SIGN;
        return ICONS[i % ICONS.length];
    }

    private void sfx(Player p, Sound s, float pitch) {
        p.playSound(p.getLocation(), s, 0.8f, pitch);
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player staff)) return;
        if (e.getClickedInventory() == null || e.getClickedInventory().getHolder() != m) return;
        String val = m.actions.get(e.getSlot());
        if (val == null) return;
        Bukkit.getScheduler().runTask(this, () -> handle(staff, m, val));
    }

    private void handle(Player staff, Menu m, String val) {
        if (val.equals(CLOSE)) {
            sfx(staff, Sound.UI_BUTTON_CLICK, 0.8f);
            staff.closeInventory();
            return;
        }
        if (val.equals(BACK)) {
            sfx(staff, Sound.UI_BUTTON_CLICK, 0.8f);
            switch (m.type) {
                case WARN_REASON, MUTE_REASON -> openMain(staff, m.target);
                case WARN_LEVEL -> openReasons(staff, m.target, true);
                case MUTE_TIME -> openReasons(staff, m.target, false);
                default -> { }
            }
            return;
        }
        switch (m.type) {
            case MAIN -> {
                sfx(staff, Sound.UI_BUTTON_CLICK, 1.2f);
                openReasons(staff, m.target, val.equals("warn"));
            }
            case WARN_REASON, MUTE_REASON -> {
                boolean warn = m.type == Type.WARN_REASON;
                sfx(staff, Sound.BLOCK_NOTE_BLOCK_PLING, 1.4f);
                if (val.equals(CUSTOM)) {
                    pending.put(staff.getUniqueId(), new Pending(m.target, warn));
                    staff.closeInventory();
                    staff.sendMessage(txt("Type the reason in chat (or type 'cancel'):", CYAN));
                } else if (warn) {
                    openLevels(staff, m.target, val);
                } else {
                    openTimes(staff, m.target, val);
                }
            }
            case WARN_LEVEL -> {
                staff.closeInventory();
                applyWarn(staff, m.target, m.reason, val);
            }
            case MUTE_TIME -> {
                staff.closeInventory();
                applyMute(staff, m.target, m.reason, val);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pending.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();

        // staff typing a custom reason
        Pending pd = pending.remove(p.getUniqueId());
        if (pd != null) {
            e.setCancelled(true);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
            if (text.equalsIgnoreCase("cancel") || text.isEmpty()) {
                p.sendMessage(txt("Cancelled.", GRAY));
                return;
            }
            final String reason = text.length() > 100 ? text.substring(0, 100) : text;
            Bukkit.getScheduler().runTask(this, () -> {
                sfx(p, Sound.BLOCK_NOTE_BLOCK_PLING, 1.6f);
                if (pd.warn()) openLevels(p, pd.target(), reason);
                else openTimes(p, pd.target(), reason);
            });
            return;
        }

        // muted player trying to talk
        MuteInfo mi = mutes.get(p.getUniqueId());
        if (mi == null) return;
        long left = mi.until() - System.currentTimeMillis();
        if (left <= 0) {
            mutes.remove(p.getUniqueId());
            return;
        }
        e.setCancelled(true);
        p.sendMessage(txt("You are muted for " + fmt(left) + " more. Reason: " + mi.reason(), RED));
    }

    // --------------------------------------------------------------- actions

    private void applyWarn(Player staff, UUID id, String reason, String level) {
        Player t = Bukkit.getPlayer(id);
        if (t == null) {
            staff.sendMessage(txt("That player went offline.", RED));
            sfx(staff, Sound.ENTITY_VILLAGER_NO, 1.0f);
            return;
        }
        TextColor col = switch (level) {
            case "HIGH" -> RED;
            case "MEDIUM" -> ORANGE;
            default -> GREEN;
        };
        float vol = level.equals("HIGH") ? 1.5f : 1.0f;

        t.showTitle(Title.title(
                Component.text(sc("you are warned"), RED),
                Component.text(sc("by ") + staff.getName() + "  |  " + reason, YELLOW),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1))));
        t.playSound(t.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, vol, 1.0f);
        t.playSound(t.getLocation(), Sound.BLOCK_BELL_USE, 0.8f, 0.6f);

        Bukkit.broadcast(prefix()
                .append(txt(t.getName(), WHITE))
                .append(txt(" was warned by ", GRAY))
                .append(txt(staff.getName(), WHITE))
                .append(txt(" \u00b7 " + reason + " \u00b7 ", GRAY))
                .append(txt(level.toLowerCase(), col)));

        sfx(staff, Sound.ENTITY_PLAYER_LEVELUP, 1.2f);
        getLogger().info(staff.getName() + " warned " + t.getName() + " [" + level + "]: " + reason);
    }

    private void applyMute(Player staff, UUID id, String reason, String duration) {
        long ms = parse(duration);
        mutes.put(id, new MuteInfo(System.currentTimeMillis() + ms, reason, staff.getName()));
        saveMutes();

        String name = nameOf(id);
        Player t = Bukkit.getPlayer(id);
        if (t != null) {
            t.showTitle(Title.title(
                    Component.text(sc("you are muted"), RED),
                    Component.text(label(duration) + "  |  " + reason, YELLOW),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1))));
            t.playSound(t.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7f, 0.8f);
        }
        Bukkit.broadcast(prefix()
                .append(txt(name, WHITE))
                .append(txt(" was muted by ", GRAY))
                .append(txt(staff.getName(), WHITE))
                .append(txt(" \u00b7 " + reason + " \u00b7 ", GRAY))
                .append(txt(label(duration), RED)));

        sfx(staff, Sound.ENTITY_PLAYER_LEVELUP, 1.2f);
        getLogger().info(staff.getName() + " muted " + name + " for " + duration + ": " + reason);
    }

    // --------------------------------------------------------------- helpers

    private Component txt(String s, TextColor c) {
        return Component.text(s, c);
    }

    private Component prefix() {
        return Component.text(sc("punish") + " \u00bb ", DARKRED);
    }

    private long parse(String d) {
        long n = Long.parseLong(d.substring(0, d.length() - 1));
        return switch (Character.toLowerCase(d.charAt(d.length() - 1))) {
            case 'h' -> n * 3_600_000L;
            case 'd' -> n * 86_400_000L;
            default -> n * 60_000L;
        };
    }

    private String label(String d) {
        long n = Long.parseLong(d.substring(0, d.length() - 1));
        String unit = switch (Character.toLowerCase(d.charAt(d.length() - 1))) {
            case 'h' -> "hour";
            case 'd' -> "day";
            default -> "minute";
        };
        return n + " " + unit + (n == 1 ? "" : "s");
    }

    private String fmt(long ms) {
        long s = ms / 1000;
        long h = s / 3600, mi = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return h + "h " + mi + "m";
        if (mi > 0) return mi + "m " + sec + "s";
        return sec + "s";
    }
}
