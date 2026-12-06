package com.yourname;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class HeadSteal extends JavaPlugin implements Listener {

    private NamespacedKey killsKey;
    private static final int MAX_SERVER_POOL = 10; // 10 base + 10 pool = 20 hearts max in server
    private final Map<UUID, ItemStack[]> savedHeadsOnPveDeath = new HashMap<>();
    private final Map<UUID, Location> lastSafeGround = new HashMap<>();

    @Override
    public void onEnable() {
        killsKey = new NamespacedKey(this, "player_kills");
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    private int getClaimedPool() {
        return getConfig().getInt("claimed_pool", 0);
    }

    private void setClaimedPool(int amount) {
        getConfig().set("claimed_pool", Math.max(0, Math.min(MAX_SERVER_POOL, amount)));
        saveConfig();
    }

    // Track the last solid block the player stood on (for End/void rescues)
    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        Player player = event.getPlayer();
        Location loc = event.getTo();
        if (loc.getBlock().getRelative(BlockFace.DOWN).getType().isSolid()) {
            lastSafeGround.put(player.getUniqueId(), loc.clone());
        }
    }

    // Prevent dying to the Void (teleports back to last solid land)
    @EventHandler
    public void onVoidDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;

        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            player.setFallDistance(0f);

            Location safe = lastSafeGround.get(player.getUniqueId());
            if (safe != null && safe.getWorld() != null && safe.getWorld().equals(player.getWorld())) {
                player.teleport(safe);
            } else {
                player.teleport(player.getWorld().getSpawnLocation());
            }
            player.sendMessage("§bYou fell into the void and were returned safely to land!");
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();

        boolean killedByPlayer = (killer != null && !killer.equals(victim));

        // 1. If died to Mobs/Lava/Fall Damage (NOT a player): Drop normal loot, keep hearts, strength & heads!
        if (!killedByPlayer) {
            ItemStack[] heads = victim.getInventory().all(Material.PLAYER_HEAD).values().toArray(new ItemStack[0]);
            if (heads.length > 0) {
                savedHeadsOnPveDeath.put(victim.getUniqueId(), heads);
                event.getDrops().removeIf(item -> item.getType() == Material.PLAYER_HEAD);
            }
            victim.sendMessage("§eYou died to a mob/environment! You dropped your normal loot, but kept your hearts, strength, and heads.");
            return;
        }

        // 2. Killed by a Player (PvP): Check Victim's Kills
        PersistentDataContainer victimPdc = victim.getPersistentDataContainer();
        int victimKills = victimPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);

        if (victimKills > 0) {
            setClaimedPool(getClaimedPool() - victimKills);
            victimPdc.set(killsKey, PersistentDataType.INTEGER, 0);

            AttributeInstance victimHealth = victim.getAttribute(Attribute.MAX_HEALTH);
            if (victimHealth != null) {
                victimHealth.setBaseValue(20.0);
            }

            AttributeInstance victimDamage = victim.getAttribute(Attribute.ATTACK_DAMAGE);
            if (victimDamage != null) {
                victimDamage.setBaseValue(1.0);
            }

            event.getDrops().removeIf(item -> item.getType() == Material.PLAYER_HEAD);
            victim.sendMessage("§cYou were killed by " + killer.getName() + " and lost all your stolen hearts, strength, and heads!");
        } else {
            victim.sendMessage("§aYou had 0 kills, so your new-player protection kept your stats safe!");
        }

        // 3. Reward Killer ONLY if the server pool has unclaimed power
        int claimed = getClaimedPool();
        if (claimed < MAX_SERVER_POOL) {
            setClaimedPool(claimed + 1);

            PersistentDataContainer killerPdc = killer.getPersistentDataContainer();
            int killerKills = killerPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0) + 1;
            killerPdc.set(killsKey, PersistentDataType.INTEGER, killerKills);

            AttributeInstance killerHealth = killer.getAttribute(Attribute.MAX_HEALTH);
            if (killerHealth != null) {
                killerHealth.setBaseValue(Math.min(40.0, killerHealth.getBaseValue() + 2.0));
            }

            AttributeInstance killerDamage = killer.getAttribute(Attribute.ATTACK_DAMAGE);
            if (killerDamage != null) {
                killerDamage.setBaseValue(Math.min(11.0, killerDamage.getBaseValue() + 1.0));
            }

            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                meta.setOwningPlayer(victim);
                meta.setDisplayName("§6" + victim.getName() + "'s Head");
                head.setItemMeta(meta);
            }
            victim.getWorld().dropItemNaturally(victim.getLocation(), head);

            killer.sendMessage("§aYou claimed a heart, strength, and " + victim.getName() + "'s head! (" + (claimed + 1) + "/10 server power claimed)");
        } else {
            killer.sendMessage("§cAll 20 hearts and max strength are already claimed! Kill the player holding them to steal their power!");
        }
    }

    // Give back saved player heads on respawn after dying to a mob
    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (savedHeadsOnPveDeath.containsKey(player.getUniqueId())) {
            ItemStack[] heads = savedHeadsOnPveDeath.remove(player.getUniqueId());
            for (ItemStack head : heads) {
                player.getInventory().addItem(head);
            }
        }
    }
  }
              
