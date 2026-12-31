package com.zyrox.gift;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;

public final class ZyroxGift extends JavaPlugin implements Listener {

    private static final int SIZE = 27;

    private final YamlConfiguration gifts = new YamlConfiguration();
    private final Set<String> editing = new HashSet<>();
    private File giftsFile;
    private boolean loaded;

    private static final class Editor implements InventoryHolder {
        private final String name;
        private Inventory inventory;

        private Editor(String name) {
            this.name = name;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        giftsFile = new File(getDataFolder(), "gifts.yml");
        if (!giftsFile.exists()) {
            saveResource("gifts.yml", false);
        }
        try {
            gifts.load(giftsFile);
            loaded = true;
        } catch (IOException | InvalidConfigurationException e) {
            // Disable rather than overwrite a file we could not read.
            getLogger().log(Level.SEVERE, "Cannot read gifts.yml. Fix it and restart.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        if (!loaded) {
            return;
        }
        // Listeners do not run during disable, so save open editors here.
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Editor editor) {
                store(editor, player);
                player.closeInventory();
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("zyroxgift.admin")) {
            error(sender, "You do not have permission.");
            return true;
        }
        if (args.length < 2) {
            help(sender);
            return true;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        String name = args[1].toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}")) {
            error(sender, "Gift names: 1-32 letters, numbers, _ or -.");
            return true;
        }
        if (action.equals("create") && args.length == 2) {
            open(sender, name, true);
        } else if (action.equals("edit") && args.length == 2) {
            open(sender, name, false);
        } else if (action.equals("give") && args.length == 3) {
            give(sender, name, args[2]);
        } else {
            help(sender);
        }
        return true;
    }

    private void open(CommandSender sender, String name, boolean create) {
        if (!(sender instanceof Player player)) {
            error(sender, "Only a player can open the editor.");
            return;
        }
        boolean exists = gifts.contains("gifts." + name);
        if (create && exists) {
            error(sender, "That gift exists. Use /gift edit " + name);
            return;
        }
        if (!create && !exists) {
            error(sender, "No gift named " + name + ".");
            return;
        }
        if (editing.contains(name)) {
            error(sender, "That gift is already being edited.");
            return;
        }
        Editor editor = new Editor(name);
        editor.inventory = getServer().createInventory(editor, SIZE, Component.text("Gift: " + name));
        if (!create) {
            ItemStack[] items = load(sender, name);
            if (items == null) {
                return;
            }
            editor.inventory.setContents(items);
        }
        if (player.openInventory(editor.inventory) != null) {
            editing.add(name);
        } else {
            error(sender, "Could not open the editor.");
        }
    }

    private ItemStack[] load(CommandSender sender, String name) {
        List<String> data = gifts.getStringList("gifts." + name + ".items");
        ItemStack[] items = new ItemStack[SIZE];
        try {
            for (int i = 0; i < Math.min(SIZE, data.size()); i++) {
                if (!data.get(i).isEmpty()) {
                    items[i] = ItemStack.deserializeBytes(Base64.getDecoder().decode(data.get(i)));
                }
            }
        } catch (RuntimeException e) {
            getLogger().log(Level.SEVERE, "Bad item data in gift " + name, e);
            error(sender, "This gift has damaged data. See the console.");
            return null;
        }
        return items;
    }

    private void store(Editor editor, Player player) {
        List<String> data = new ArrayList<>(SIZE);
        for (ItemStack item : editor.inventory.getContents()) {
            data.add(item == null || item.isEmpty()
                    ? "" : Base64.getEncoder().encodeToString(item.serializeAsBytes()));
        }
        gifts.set("gifts." + editor.name + ".items", data);
        editing.remove(editor.name);
        try {
            save();
            success(player, "Saved gift " + editor.name + ".");
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not save gifts.yml", e);
            error(player, "Save FAILED. Check the console before restarting.");
        }
    }

    // Write a temporary file first, keep a backup, then swap it in.
    private void save() throws IOException {
        File temp = new File(getDataFolder(), "gifts.yml.tmp");
        gifts.save(temp);
        if (giftsFile.exists()) {
            Files.copy(giftsFile.toPath(), new File(getDataFolder(), "gifts.yml.bak").toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(temp.toPath(), giftsFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private void give(CommandSender sender, String name, String playerName) {
        if (!gifts.contains("gifts." + name)) {
            error(sender, "No gift named " + name + ".");
            return;
        }
        Player target = getServer().getPlayerExact(playerName);
        if (target == null || target.isDead()) {
            error(sender, playerName + " is offline or dead. Gift not given.");
            return;
        }
        ItemStack[] items = load(sender, name);
        if (items == null) {
            return;
        }
        ItemStack box = new ItemStack(Material.SHULKER_BOX);
        BlockStateMeta meta = (BlockStateMeta) box.getItemMeta();
        ShulkerBox state = (ShulkerBox) meta.getBlockState();
        boolean empty = true;
        for (int i = 0; i < SIZE; i++) {
            if (items[i] != null) {
                state.getSnapshotInventory().setItem(i, items[i]);
                empty = false;
            }
        }
        if (empty) {
            error(sender, "Gift " + name + " is empty.");
            return;
        }
        meta.setBlockState(state);
        meta.displayName(Component.text(
                getConfig().getString("box-name", "%gift% Gift").replace("%gift%", name)));
        box.setItemMeta(meta);

        for (ItemStack left : target.getInventory().addItem(box).values()) {
            target.getWorld().dropItem(target.getLocation(), left).setOwner(target.getUniqueId());
            success(target, "Inventory full: your gift was dropped at your feet.");
        }
        success(target, "You received the " + name + " gift.");
        success(sender, "Gave " + name + " to " + target.getName() + ".");
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof Editor editor
                && event.getPlayer() instanceof Player player) {
            store(editor, player);
        }
    }

    // Shulker Boxes cannot go inside Shulker Boxes.
    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Editor)) {
            return;
        }
        ItemStack hotbar = event.getHotbarButton() >= 0
                ? event.getWhoClicked().getInventory().getItem(event.getHotbarButton()) : null;
        ItemStack offhand = event.getClick() == ClickType.SWAP_OFFHAND
                ? event.getWhoClicked().getInventory().getItemInOffHand() : null;
        if (isShulker(event.getCurrentItem()) || isShulker(event.getCursor())
                || isShulker(hotbar) || isShulker(offhand)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Editor
                && isShulker(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    private boolean isShulker(ItemStack item) {
        return item != null && Tag.SHULKER_BOXES.isTagged(item.getType());
    }

    private void help(CommandSender sender) {
        success(sender, "/gift create <name>");
        success(sender, "/gift edit <name>");
        success(sender, "/gift give <name> <player>");
    }

    private void success(CommandSender sender, String text) {
        sender.sendMessage(Component.text(text, NamedTextColor.GREEN));
    }

    private void error(CommandSender sender, String text) {
        sender.sendMessage(Component.text(text, NamedTextColor.RED));
    }
}
