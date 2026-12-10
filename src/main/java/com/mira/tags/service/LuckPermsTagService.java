package com.mira.tags.service;

import com.mira.tags.MiraTagsPlugin;
import com.mira.tags.model.TagDefinition;
import com.mira.tags.util.Text;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.PermissionNode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import net.luckperms.api.node.types.SuffixNode;
import java.util.Optional;

public final class LuckPermsTagService {
    private final MiraTagsPlugin plugin;
    private final TagRegistry registry;
    private final PlayerTagDataService playerData;
    private final LuckPerms luckPerms;

    public LuckPermsTagService(MiraTagsPlugin plugin, TagRegistry registry, PlayerTagDataService playerData) {
        this.plugin = plugin;
        this.registry = registry;
        this.playerData = playerData;
        this.luckPerms = LuckPermsProvider.get();
    }

    public boolean grant(UUID playerId, String tagId) {
        return changePermission(playerId, tagId, null, false);
    }

    public boolean grantTimed(UUID playerId, String tagId, Duration duration) {
        if (duration == null || duration.isZero() || duration.isNegative()) return false;
        return changePermission(playerId, tagId, Instant.now().plus(duration), false);
    }

    public boolean revoke(UUID playerId, String tagId) {
        return changePermission(playerId, tagId, null, true);
    }

    private boolean changePermission(UUID playerId, String tagId, Instant expiry, boolean revoke) {
        TagDefinition tag = registry.find(tagId).orElse(null);
        if (tag == null || tag.permission().isBlank()) return false;
        try {
            User user = luckPerms.getUserManager().getUser(playerId);
            if (user == null) user = luckPerms.getUserManager().loadUser(playerId).join();
            var existing = user.getNodes(NodeType.PERMISSION).stream()
                    .filter(node -> node.getKey().equalsIgnoreCase(tag.permission())
                            && node.getContexts().isEmpty()).toList();
            if (!revoke && existing.stream().anyMatch(node -> node.getValue() && !node.hasExpiry())) return false;
            if (revoke && existing.isEmpty()) return false;
            for (var node : existing) user.data().remove(node);
            PermissionNode added = null;
            if (!revoke) {
                var builder = PermissionNode.builder(tag.permission()).value(true);
                if (expiry != null) builder.expiry(expiry);
                added = builder.build();
                user.data().add(added);
            }
            try {
                luckPerms.getUserManager().saveUser(user).join();
            } catch (RuntimeException failure) {
                if (added != null) user.data().remove(added);
                for (var node : existing) user.data().add(node);
                throw failure;
            }
            if (revoke) playerData.revoke(playerId, tag.id());
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Could not save tag permission for " + playerId + ": " + exception.getMessage());
            return false;
        }
    }

    // Import old YAML grants once per player; never recreate permissions after manual revocation.
    public void migrateLegacyGrants(Player player) {
        UUID id = player.getUniqueId();
        if (playerData.permissionsMigrated(id)) return;
        User user = luckPerms.getUserManager().getUser(id);
        if (user == null) return;
        boolean complete = true;
        for (String tagId : playerData.grants(id)) {
            TagDefinition tag = registry.find(tagId).orElse(null);
            if (tag == null || tag.permission().isBlank()) { complete = false; continue; }
            boolean direct = user.getNodes(NodeType.PERMISSION).stream().anyMatch(node ->
                    node.getKey().equalsIgnoreCase(tag.permission()) && node.getValue()
                            && node.getContexts().isEmpty() && !node.hasExpired());
            if (!direct && !changePermission(id, tagId, playerData.expiresAt(id, tagId).orElse(null), false)) complete = false;
        }
        if (complete) playerData.markPermissionsMigrated(id);
    }

    public boolean owns(Player player, TagDefinition tag) {
        if (tag.id().startsWith("custom_") && !registry.customOwnedBy(tag.id(), player.getUniqueId())) return false;
        return tag.defaultUnlocked()
                || (!tag.permission().isBlank() && player.hasPermission(tag.permission()));
    }

    public boolean owns(Player player, String tagId) {
        return registry.find(tagId).map(tag -> owns(player, tag)).orElse(false);
    }

    public boolean equip(Player player, String tagId) {
        Optional<TagDefinition> found = registry.find(tagId);
        if (found.isEmpty() || !owns(player, found.get())) return false;

        clearManagedSuffix(player);
        if (!dispatchSuffixCommand(player, found.get())) return false;

        playerData.setActive(player.getUniqueId(), found.get().id());
        return true;
    }

    public void clear(Player player) {
        clearManagedSuffix(player);
        playerData.clearActive(player.getUniqueId());
    }

    public void applyActive(Player player) {
        migrateLegacyGrants(player);
        Optional<String> active = playerData.active(player.getUniqueId());
        if (active.isEmpty()) {
            clearManagedSuffix(player);
            return;
        }

        Optional<TagDefinition> found = registry.find(active.get());
        if (found.isEmpty() || !owns(player, found.get())) {
            clear(player);
            return;
        }
        apply(player, found.get());
    }

    public void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) applyActive(player);
    }

    public void removeApplied(Player player) {
        clearManagedSuffix(player);
    }

    public void shutdown() {
        for (Player player : Bukkit.getOnlinePlayers()) clearManagedSuffix(player);
    }

    private void apply(Player player, TagDefinition tag) {
        User user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) applyActive(player);
            }, 1L);
            return;
        }

        if (hasDesiredSuffix(user, tag)) return;

        clearManagedSuffix(user);
        if (!dispatchSuffixCommand(player, tag)) {
            plugin.getLogger().warning("LuckPerms did not accept MiraTag suffix command for " + player.getName()
                    + " and tag " + tag.id());
        }
    }

    private boolean hasDesiredSuffix(User user, TagDefinition tag) {
        String raw = tag.suffix();
        if (raw == null) return false;
        String translated = Text.section(raw);

        return user.getNodes(NodeType.SUFFIX).stream().anyMatch(node ->
                node.getPriority() == 0
                        && translated.equals(node.getMetaValue()));
    }

    private boolean dispatchSuffixCommand(Player player, TagDefinition tag) {
        String suffix = tag.suffix();
        if (suffix == null || suffix.isBlank()) return false;
        User user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) return false;
        user.data().add(SuffixNode.builder(Text.section(suffix), 0).build());
        try {
            luckPerms.getUserManager().saveUser(user).join();
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Could not save tag suffix for " + player.getName());
            return false;
        }
    }

    private void clearManagedSuffix(Player player) {
        User user = luckPerms.getUserManager().getUser(player.getUniqueId());
        if (user == null) return;
        clearManagedSuffix(user);
        luckPerms.getUserManager().saveUser(user);
    }

    private void clearManagedSuffix(User user) {
        user.data().clear(NodeType.SUFFIX.predicate(node -> isMiraTagSuffix(node.getPriority(), node.getMetaValue())));
        luckPerms.getUserManager().saveUser(user);
    }

    private boolean isMiraTagSuffix(int priority, String value) {
        if (priority != 0 && priority != 500) return false;
        if (value == null) return false;

        return registry.enabledTags().stream().anyMatch(tag ->
                value.equals(tag.suffix()) || value.equals(Text.section(tag.suffix())) || value.equals(Text.legacySection(tag.suffix())));
    }
}
