package me.redth.statsoverlay.denick;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SkinDenickTest {
    private static final UUID NICKED_ID = UUID.fromString("12345678-1234-1234-8234-123456789abc");
    private static final UUID ACCOUNT_ID = UUID.fromString("12345678-1234-4234-8234-123456789abc");
    private static final String NICK_SKIN = "4c7b0468044bfecacc43d00a3a69335a834b73937688292c20d3988cae58248d";
    private static final String OWN_SKIN = "aaaabbbbccccdddd";

    @Test
    public void onlyVersionOneUuidsAreNicked() {
        assertTrue(SkinDenick.isNicked(new GameProfile(NICKED_ID, "Nick")));
        assertFalse(SkinDenick.isNicked(new GameProfile(ACCOUNT_ID, "Player")));
        assertFalse(SkinDenick.isNicked(new GameProfile(null, "Nobody")));
        assertFalse(SkinDenick.isNicked(null));
    }

    @Test
    public void ownSkinRevealsTheRealName() {
        GameProfile nick = nicked("Nick", textures("RealName", OWN_SKIN));

        assertEquals("RealName", SkinDenick.realName(nick, Set.of(NICK_SKIN)::contains));
    }

    @Test
    public void defaultNickSkinRevealsNothing() {
        GameProfile nick = nicked("Nick", textures("SkinOwner", NICK_SKIN));

        assertNull(SkinDenick.realName(nick, Set.of(NICK_SKIN)::contains));
    }

    @Test
    public void missingOrUnreadableTexturesRevealNothing() {
        assertNull(SkinDenick.realName(new GameProfile(NICKED_ID, "Nick"), hash -> false));
        assertNull(SkinDenick.realName(nicked("Nick", "not base64!"), hash -> false));
        assertNull(SkinDenick.realName(nicked("Nick", encode("{\"profileName\":\"RealName\",\"textures\":{}}")), hash -> false));
        assertNull(SkinDenick.realName(nicked("Nick", encode("[]")), hash -> false));
        assertNull(SkinDenick.realName(nicked("Nick", encode("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + OWN_SKIN + "\"}}}")), hash -> false));
    }

    @Test
    public void skinNamingTheNickItselfRevealsNothing() {
        assertNull(SkinDenick.realName(nicked("Nick", textures("nick", OWN_SKIN)), hash -> false));
    }

    @Test
    public void decodeReadsTheHashFromTheSkinUrl() {
        SkinDenick.Skin skin = SkinDenick.decode(textures("Owner", OWN_SKIN));

        assertEquals(new SkinDenick.Skin("Owner", OWN_SKIN), skin);
    }

    private static GameProfile nicked(String name, String textures) {
        GameProfile profile = new GameProfile(NICKED_ID, name);
        profile.getProperties().put("textures", new Property("textures", textures));
        return profile;
    }

    private static String textures(String profileName, String hash) {
        return encode("{\"timestamp\":1,\"profileId\":\"" + ACCOUNT_ID.toString().replace("-", "")
                + "\",\"profileName\":\"" + profileName + "\",\"textures\":{\"SKIN\":{\"url\":"
                + "\"http://textures.minecraft.net/texture/" + hash + "\"}}}");
    }

    private static String encode(String json) {
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
