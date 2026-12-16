package me.redth.statsoverlay.denick;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.function.Predicate;

/**
 * Reads the real name from a nicked player's skin. The tab-list "textures"
 * property is base64 JSON naming the account the skin belongs to; unless the
 * skin is one of Hypixel's default nick skins, that account is the player.
 */
public final class SkinDenick {
    private SkinDenick() {
    }

    /** What the textures property says, or null when it can't be read. */
    record Skin(String profileName, String hash) {
    }

    /** Whether Hypixel marks this profile as nicked: its tab-list UUID is version 1. */
    public static boolean isNicked(GameProfile profile) {
        return profile != null && profile.getId() != null && profile.getId().version() == 1;
    }

    /** The real name this nicked profile's skin reveals, or null. */
    public static String realName(GameProfile profile, Predicate<String> isNickSkin) {
        if (profile == null) {
            return null;
        }
        Collection<Property> textures = profile.getProperties().get("textures");
        if (textures.isEmpty()) {
            return null;
        }
        Skin skin = decode(textures.iterator().next().getValue());
        if (skin == null || skin.profileName() == null || isNickSkin.test(skin.hash())) {
            return null;
        }
        // A skin naming the nick itself tells us nothing.
        return skin.profileName().equalsIgnoreCase(profile.getName()) ? null : skin.profileName();
    }

    /** Decodes {"profileName": ..., "textures": {"SKIN": {"url": ".../<hash>"}}}. */
    static Skin decode(String base64) {
        try {
            String json = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            JsonObject root = new JsonParser().parse(json).getAsJsonObject();
            JsonObject textures = root.getAsJsonObject("textures");
            JsonObject skin = textures == null ? null : textures.getAsJsonObject("SKIN");
            JsonElement url = skin == null ? null : skin.get("url");
            if (url == null || !url.isJsonPrimitive()) {
                return null;
            }
            String value = url.getAsString();
            String hash = value.substring(value.lastIndexOf('/') + 1);
            if (hash.isEmpty()) {
                return null;
            }
            JsonElement name = root.get("profileName");
            return new Skin(name != null && name.isJsonPrimitive() ? name.getAsString() : null, hash);
        } catch (RuntimeException e) {
            // Bad base64 or JSON.
            return null;
        }
    }
}
