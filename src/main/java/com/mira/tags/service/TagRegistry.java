package com.mira.tags.service;

import com.mira.tags.MiraTagsPlugin;
import com.mira.tags.model.TagDefinition;
import com.mira.tags.util.TagIds;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class TagRegistry {
    private final MiraTagsPlugin plugin;
    private final File file;
    private final Map<String, TagDefinition> tags = new LinkedHashMap<>();

    public TagRegistry(MiraTagsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tags.yml");
        reload();
    }

    public synchronized void reload() {
        tags.clear();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("tags");
        if (section == null) return;

        for (String rawId : section.getKeys(false)) {
            ConfigurationSection tag = section.getConfigurationSection(rawId);
            if (tag == null || !tag.getBoolean("enabled", true)) continue;

            String id = TagIds.normalize(rawId);
            if (id.isBlank()) {
                plugin.getLogger().warning("Ignoring tag with invalid id: " + rawId);
                continue;
            }

            Material icon = Material.matchMaterial(tag.getString("icon", "NAME_TAG"));
            if (icon == null || icon.isAir()) icon = Material.NAME_TAG;

            String displayName = tag.getString("display-name", "&f" + id);
            String suffix = tag.getString("suffix", " &7[" + id + "]");
            String permission = tag.getString("permission", "miratags.tag." + id).trim();
            if (permission.isBlank()) permission = "miratags.tag." + id;
            boolean defaultUnlocked = tag.getBoolean("default-unlocked", false);
            int sortOrder = tag.getInt("sort-order", 100);
            List<String> description = new ArrayList<>(tag.getStringList("description"));

            tags.put(id, new TagDefinition(id, displayName, suffix, icon, permission,
                    defaultUnlocked, sortOrder, List.copyOf(description)));
        }
    }

    public synchronized TagDefinition create(String requestedName, String requestedSuffix) throws IOException {
        String name = requestedName == null ? "" : requestedName.trim();
        String id = TagIds.normalize(name);
        if (id.isBlank()) throw new IllegalArgumentException("Tag name does not produce a valid id.");
        if (tags.containsKey(id)) throw new IllegalArgumentException("A tag with id '" + id + "' already exists.");

        String suffix = requestedSuffix == null ? "" : requestedSuffix.trim();
        if (suffix.isBlank()) throw new IllegalArgumentException("Tag suffix cannot be blank.");
        suffix = " " + suffix;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String path = "tags." + id;
        if (yaml.contains(path)) throw new IllegalArgumentException("A tag with id '" + id + "' already exists on disk.");

        yaml.set(path + ".enabled", true);
        yaml.set(path + ".display-name", "&f" + name);
        yaml.set(path + ".suffix", suffix);
        yaml.set(path + ".icon", "NAME_TAG");
        yaml.set(path + ".permission", "miratags.tag." + id);
        yaml.set(path + ".default-unlocked", false);
        yaml.set(path + ".sort-order", 100);
        yaml.set(path + ".description", List.of("&7Created in-game with &f/mtags add&7."));
        yaml.save(file);

        reload();
        return find(id).orElseThrow(() -> new IllegalStateException("Tag was saved but did not reload: " + id));
    }

    public synchronized TagDefinition createCustom(java.util.UUID issue, java.util.UUID owner, String name, String suffix) throws IOException {
        String id = "custom_" + issue.toString().replace("-", "");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String receipt = "custom-receipts." + issue;
        String path = "tags." + id;
        if (yaml.contains(receipt)) {
            if (!owner.toString().equals(yaml.getString(receipt + ".owner"))) throw new IllegalArgumentException("This voucher has already been claimed.");
            return find(id).orElseThrow(() -> new IllegalArgumentException("This custom tag has been removed or disabled."));
        }
        if (yaml.contains(path)) throw new IllegalArgumentException("Tag ID already exists.");
        ConfigurationSection section = yaml.getConfigurationSection("tags");
        String normalized = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (section != null) for (String key : section.getKeys(false)) {
            String existing = section.getString(key + ".display-name", key).replaceAll("(?i)&[0-9a-fk-or]", "").toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
            if (existing.equals(normalized)) throw new IllegalArgumentException("That tag name is already in use.");
        }
        yaml.set(path + ".enabled", true);
        yaml.set(path + ".display-name", "&f" + name);
        yaml.set(path + ".suffix", " " + suffix);
        yaml.set(path + ".icon", "NAME_TAG");
        yaml.set(path + ".permission", "miratags.tag." + id);
        yaml.set(path + ".default-unlocked", false);
        yaml.set(path + ".sort-order", 200);
        yaml.set(path + ".description", List.of("&7Personal custom tag"));
        yaml.set(path + ".custom-owner", owner.toString());
        yaml.set(receipt + ".owner", owner.toString());
        yaml.set(receipt + ".created", java.time.Instant.now().toString());
        yaml.set(receipt + ".name", name);
        yaml.set(receipt + ".suffix", suffix);
        java.nio.file.Path temp = java.nio.file.Files.createTempFile(file.toPath().getParent(), "tags-", ".tmp");
        try {
            yaml.save(temp.toFile());
            java.nio.file.Files.move(temp, file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally { java.nio.file.Files.deleteIfExists(temp); }
        reload();
        return find(id).orElseThrow();
    }

    public boolean customOwnedBy(String id, java.util.UUID owner) {
        if (!id.startsWith("custom_")) return false;
        return owner.toString().equals(YamlConfiguration.loadConfiguration(file).getString("tags." + id + ".custom-owner"));
    }

    public synchronized boolean delete(String requestedId) throws IOException {
        String id = TagIds.normalize(requestedId);
        if (id.isBlank()) return false;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = yaml.getConfigurationSection("tags");
        if (section == null) return false;

        String rawKey = section.getKeys(false).stream()
                .filter(key -> TagIds.normalize(key).equals(id))
                .findFirst()
                .orElse(null);
        if (rawKey == null) return false;

        yaml.set("tags." + rawKey, null);
        yaml.save(file);
        reload();
        return true;
    }

    public Optional<TagDefinition> find(String id) {
        return Optional.ofNullable(tags.get(TagIds.normalize(id)));
    }

    public Collection<TagDefinition> enabledTags() {
        return tags.values().stream()
                .sorted(Comparator.comparingInt(TagDefinition::sortOrder).thenComparing(TagDefinition::id))
                .toList();
    }

    public Collection<String> ids() {
        return enabledTags().stream().map(TagDefinition::id).toList();
    }
}
