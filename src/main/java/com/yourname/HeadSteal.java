package com.yourname;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class HeadSteal extends JavaPlugin implements Listener {

    private NamespacedKey killsKey;
    private Attribute maxHealthAttr;
    private Attribute attackDamageAttr;

    private static final int MAX_STOLEN_LEVEL = 10;
    private static final double BASE_HEALTH = 20.0;
    private static final double MAX_HEALTH = 40.0;
    private static final double BASE_DAMAGE = 1.0;
    private static final double MAX_DAMAGE = 11.0;

    private final Map<UUID, ItemStack[]> savedHeadsOnPveDeath = new HashMap<>();
    private final Map<UUID, Location> lastSafeGround = new HashMap<>();

    @Override
    public void onEnable() {
        killsKey = new NamespacedKey(this, "player_kills");
        maxHealthAttr = resolveAttribute("MAX_HEALTH", "GENERIC_MAX_HEALTH");
        attackDamageAttr = resolveAttribute("ATTACK_DAMAGE", "GENERIC_ATTACK_DAMAGE");
        getServer().getPluginManager().registerEvents(this, this);
    }

    private Attribute resolveAttribute(String modernName, String legacyName) {
        try {
            return (Attribute) Attribute.class.getField(modernName).get(null);
        } catch (Exception e) {
            try {
                return (Attribute) Attribute.class.getField(legacyName).get(null);
            } catch (Exception ex) {
                return null;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() == null) return;
        Player player = event.getPlayer();
        Location to = event.getTo();

        if (to.getY() < player.getWorld().getMinHeight()) {
            rescueFromVoid(player);
            return;
        }

        Block below = to.getBlock().getRelative(BlockFace.DOWN);
        if (below.getType().isSolid()) {
            lastSafeGround.put(player.getUniqueId(), to.clone());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVoidDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;

        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            rescueFromVoid(player);
        }
    }

    private void rescueFromVoid(Player player) {
        player.setFallDistance(0f);
        Location safe = lastSafeGround.get(player.getUniqueId());
        if (safe != null && safe.getWorld() != null && safe.getWorld().equals(player.getWorld())) {
            player.teleport(safe);
        } else {
            player.teleport(player.getWorld().getSpawnLocation());
        }
        player.sendMessage("§bYou fell into the void and were teleported safely back to land!");
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();

        boolean killedByPlayer = (killer != null && !killer.equals(victim));

        if (!killedByPlayer) {
            ItemStack[] heads = victim.getInventory().all(Material.PLAYER_HEAD).values().toArray(new ItemStack[0]);
            if (heads.length > 0) {
                savedHeadsOnPveDeath.put(victim.getUniqueId(), heads);
                event.getDrops().removeIf(item -> item != null && item.getType() == Material.PLAYER_HEAD);
            }
            victim.sendMessage("§eYou died to environment/mobs! You kept all your hearts, strength, and heads.");
            return;
        }

        PersistentDataContainer victimPdc = victim.getPersistentDataContainer();
        int victimStolen = victimPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);

        List<ItemStack> victimCarriedHeads = new ArrayList<>();
        for (ItemStack drop : event.getDrops()) {
            if (drop != null && drop.getType() == Material.PLAYER_HEAD) {
                victimCarriedHeads.add(drop.clone());
            }
        }
        event.getDrops().removeIf(item -> item != null && item.getType() == Material.PLAYER_HEAD);

        if (victimStolen > 0) {
            victimPdc.set(killsKey, PersistentDataType.INTEGER, 0);

            AttributeInstance victimHealth = maxHealthAttr != null ? victim.getAttribute(maxHealthAttr) : null;
            if (victimHealth != null) {
                victimHealth.setBaseValue(BASE_HEALTH);
            }

            AttributeInstance victimDamage = attackDamageAttr != null ? victim.getAttribute(attackDamageAttr) : null;
            if (victimDamage != null) {
                victimDamage.setBaseValue(BASE_DAMAGE);
            }

            victim.sendMessage("§cYou were killed by " + killer.getName() + " and lost all your stolen hearts, strength, and heads (reset to 10 hearts)!");
        } else {
            victim.sendMessage("§aYou had 0 stolen stats, so you kept your 10 base hearts!");
        }

        PersistentDataContainer killerPdc = killer.getPersistentDataContainer();
        int killerCurrent = killerPdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);

        int totalGain = 1 + victimStolen;
        int killerNew = Math.min(MAX_STOLEN_LEVEL, killerCurrent + totalGain);
        int actualGained = killerNew - killerCurrent;

        killerPdc.set(killsKey, PersistentDataType.INTEGER, killerNew);

        AttributeInstance killerHealth = maxHealthAttr != null ? killer.getAttribute(maxHealthAttr) : null;
        if (killerHealth != null) {
            double newHealth = Math.min(MAX_HEALTH, BASE_HEALTH + (killerNew * 2.0));
            killerHealth.setBaseValue(newHealth);
        }

        AttributeInstance killerDamage = attackDamageAttr != null ? killer.getAttribute(attackDamageAttr) : null;
        if (killerDamage != null) {
            double newDamage = Math.min(MAX_DAMAGE, BASE_DAMAGE + (killerNew * 1.0));
            killerDamage.setBaseValue(newDamage);
        }

        int headsInKillerInv = 0;
        for (ItemStack item : killer.getInventory().getContents()) {
            if (item != null && item.getType() == Material.PLAYER_HEAD) {
                headsInKillerInv += item.getAmount();
            }
        }

        int headSpace = Math.max(0, MAX_STOLEN_LEVEL - headsInKillerInv);

        for (ItemStack carriedHead : victimCarriedHeads) {
            if (headSpace <= 0) break;
            int giveAmount = Math.min(headSpace, carriedHead.getAmount());
            carriedHead.setAmount(giveAmount);
            killer.getInventory().addItem(carriedHead);
            headSpace -= giveAmount;
        }

        if (headSpace > 0) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD, 1);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (meta != null) {
                meta.setOwningPlayer(victim);
                meta.setDisplayName("§6" + victim.getName() + "'s Head");
                head.setItemMeta(meta);
            }
            killer.getInventory().addItem(head);
        }

        int totalHearts = (int) ((BASE_HEALTH + (killerNew * 2.0)) / 2);
        if (actualGained > 0) {
            killer.sendMessage("§aYou stole +" + actualGained + " Hearts, Strength & Heads from " + victim.getName() + "! (" + totalHearts + "/20 Hearts)");
        } else {
            killer.sendMessage("§eYou killed " + victim.getName() + ", but you are already at the max limit (20/20 Hearts, Max Strength & 10 Heads)!");
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (savedHeadsOnPveDeath.containsKey(player.getUniqueId())) {
            ItemStack[] heads = savedHeadsOnPveDeath.remove(player.getUniqueId());
            for (ItemStack head : heads) {
                player.getInventory().addItem(head);
            }
        }

        PersistentDataContainer pdc = player.getPersistentDataContainer();
        int stolen = pdc.getOrDefault(killsKey, PersistentDataType.INTEGER, 0);
        double expectedHealth = Math.min(MAX_HEALTH, BASE_HEALTH + (stolen * 2.0));

        AttributeInstance healthAttr = maxHealthAttr != null ? player.getAttribute(maxHealthAttr) : null;
        if (healthAttr != null && healthAttr.getBaseValue() < expectedHealth) {
            healthAttr.setBaseValue(expectedHealth);
        }
    }
    }
                                                        
