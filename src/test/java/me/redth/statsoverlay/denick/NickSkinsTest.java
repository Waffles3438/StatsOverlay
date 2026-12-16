package me.redth.statsoverlay.denick;

import org.junit.Test;

import java.util.Arrays;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NickSkinsTest {
    @Test
    public void bundledListLoadsEveryHash() {
        Set<String> bundled = NickSkins.bundled();

        assertEquals(230, bundled.size());
        assertTrue(bundled.contains("4c7b0468044bfecacc43d00a3a69335a834b73937688292c20d3988cae58248d"));
        assertTrue(bundled.contains("1d9e8dafe7d87bb7cba7eb3d8d2d5bf58eab72ecdfdf9ecce3d1c03871c0"));
    }

    @Test
    public void commentsAndBlankLinesAreSkippedAndHashesLowerCased() {
        Set<String> hashes = NickSkins.parse(Arrays.asList("# comment", "", "  ABCdef  ", "#abc", "123"));

        assertEquals(Set.of("abcdef", "123"), hashes);
    }
}
