package com.yourname;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.block.BlockFace;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public class HeadSteal extends JavaPlugin implements Listener, CommandExecutor {

    private NamespacedKey killsKey;
    private Attribute maxHealthAttr, attackDamageAttr;
    private static final int MAX_STOLEN = 10;
    private static final double BASE_HP = 20.0, MAX_HP = 40.0, BASE_DMG = 1.0, MAX_DMG = 11.0;
    private final Map<UUID, ItemStack[]> savedPveHeads = new HashMap<>();
    private final Map<UUID, Location> lastSafe = new HashMap<>();

    @Override
    public void onEnable() {
        killsKey = new NamespacedKey(this, "player_kills");
        maxHealthAttr = resolveAttr("MAX_HEALTH", "GENERIC_MAX_HEALTH");
        attackDamageAttr = resolveAttr("ATTACK_DAMAGE", "GENERIC_ATTACK_DAMAGE");
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("soulcheck") != null) getCommand("soulcheck").setExecutor(this);
    }

    private Attribute resolveAttr(String modern, String legacy) {
        try { return (Attribute) Attribute.class.getField(modern).get(null); }
        catch (Exception e) {
            try { return (Attribute) Attribute.class.getField(legacy).get(null); }
            catch (Exception ex) { return null; }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        Player target = (args.length == 0 && sender instanceof Player p) ? p : (args.length > 0 ? Bukkit.getPlayerExact(args[0]) : null);
        if (target == null) { sender.sendMessage("§cUsage: /soulcheck <online_player>"); return true; }
        int stolen = target.getPersistentDataContainer().getOrDefault(killsKey, PersistentDataType.INTEGER, 0);
        AttributeInstance hp = maxHealthAttr != null ? target.getAttribute(maxHealthAttr) : null;
        int hearts = hp != null ? (int) (hp.getBaseValue() / 2) : (10 + stolen);
        int heads = 0;
        for (ItemStack item : target.getInventory().getContents()) {
            if (item != null && item.getType() == Material.PLAYER_HEAD) heads += item.getAmount();
        }
        sender.sendMessage("§6§l--- " + target.getName() + "'s Soul Stats ---");
        sender.sendMessage("§c❤ Hearts: §f" + hearts + "/20 §7(+" + stolen + " stolen)");
        sender.sendMessage("§4⚔ Strength Bonus: §f+" + stolen + "/10");
        sender.sendMessage("§e☠ Player Heads: §f" + heads + "/10");
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo() == null) return;
        Player p = e.getPlayer();
        if (e.getTo().getY() < p.getWorld().getMinHeight()) { rescueVoid(p); return; }
        if (e.getTo().getBlock().getRelative(BlockFace.DOWN).getType().isSolid()) lastSafe.put(p.getUniqueId(), e.getTo().clone());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVoid(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            rescueVoid(p);
        }
    }

    private void rescueVoid(Player p) {
        p.setFallDistance(0f);
        Location safe = lastSafe.get(p.getUniqueId());
        p.teleport((safe != null && safe.getWorld() != null && safe.getWorld().equals(p.getWorld())) ? safe : p.getWorld().getSpawnLocation());
        p.sendMessage("§bYou fell into the void and were teleported safely back to land!");
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity(), killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) {
            ItemStack[] heads = victim.getInventory().all(Material.PLAYER_HEAD).values().toArray(new ItemStack[0]);
            if (heads.length > 0) {
                savedPveHeads.put(victim.getUniqueId(), heads);
                e.getDrops().removeIf(i -> i != null && i.getType() == Material.PLAYER_HEAD);
            }
            victim.sendMessage("§eYou died to mobs/environment! You kept all your hearts, strength, and heads.");
            return;
        }

        PersistentDataContainer vPdc = victim.getPersistentDataContainer();
        int vStolen = vPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);
        List<ItemStack> carried = new ArrayList<>();
        for (ItemStack d : e.getDrops()) if (d != null && d.getType() == Material.PLAYER_HEAD) carried.add(d.clone());
        e.getDrops().removeIf(i -> i != null && i.getType() == Material.PLAYER_HEAD);

        if (vStolen > 0) {
            vPdc.set(killsKey, PersistentDataType.INTEGER, 0);
            if (maxHealthAttr != null && victim.getAttribute(maxHealthAttr) != null) victim.getAttribute(maxHealthAttr).setBaseValue(BASE_HP);
            if (attackDamageAttr != null && victim.getAttribute(attackDamageAttr) != null) victim.getAttribute(attackDamageAttr).setBaseValue(BASE_DMG);
            victim.sendMessage("§cKilled by " + killer.getName() + "! You lost all stolen hearts, strength & heads (reset to 10 hearts).");
        } else {
            victim.sendMessage("§aYou had 0 stolen stats, so you kept your 10 base hearts!");
        }

        PersistentDataContainer kPdc = killer.getPersistentDataContainer();
        int kCur = kPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);
        int kNew = Math.min(MAX_STOLEN, kCur + 1 + vStolen);
        int gained = kNew - kCur;
        kPdc.set(killsKey, PersistentDataType.INTEGER, kNew);

        if (maxHealthAttr != null && killer.getAttribute(maxHealthAttr) != null) killer.getAttribute(maxHealthAttr).setBaseValue(Math.min(MAX_HP, BASE_HP + (kNew * 2.0)));
        if (attackDamageAttr != null && killer.getAttribute(attackDamageAttr) != null) killer.getAttribute(attackDamageAttr).setBaseValue(Math.min(MAX_DMG, BASE_DMG + kNew));

        int kHeads = 0;
        for (ItemStack i : killer.getInventory().getContents()) if (i != null && i.getType() == Material.PLAYER_HEAD) kHeads += i.getAmount();
        int space = Math.max(0, MAX_STOLEN - kHeads);
        for (ItemStack h : carried) {
            if (space <= 0) break;
            int give = Math.min(space, h.getAmount());
            h.setAmount(give);
            killer.getInventory().addItem(h);
            space -= give;
        }
        if (space > 0) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD, 1);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) { meta.setOwningPlayer(victim); meta.setDisplayName("§6" + victim.getName() + "'s Head"); head.setItemMeta(meta); }
            killer.getInventory().addItem(head);
        }
        int totalHearts = (int) ((BASE_HP + (kNew * 2.0)) / 2);
        killer.sendMessage(gained > 0 ? "§aStole +" + gained + " Hearts, Strength & Heads from " + victim.getName() + "! (" + totalHearts + "/20 Hearts)" : "§eKilled " + victim.getName() + ", already at max limit (20/20 Hearts, Max Strength & 10 Heads)!");
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (savedPveHeads.containsKey(p.getUniqueId())) {
            for (ItemStack h : savedPveHeads.remove(p.getUniqueId())) p.getInventory().addItem(h);
        }
        int stolen = p.getPersistentDataContainer().getOrDefault(killsKey, PersistentDataType.INTEGER, 0);
        double expected = Math.min(MAX_HP, BASE_HP + (stolen * 2.0));
        AttributeInstance hp = maxHealthAttr != null ? p.getAttribute(maxHealthAttr) : null;
        if (hp != null && hp.getBaseValue() < expected) hp.setBaseValue(expected);
    }
}
