package me.redth.statsoverlay.denick;

import me.redth.statsoverlay.denick.AuroraAPI.Candidate;
import me.redth.statsoverlay.denick.AuroraAPI.Counter;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class NumberDenickTest {
    @Test
    public void numberedFinalKillNamesTheKillerAndTheirCount() {
        assertEquals(new NumberDenick.Counted(Counter.FINALS, "Nicked_1", 1234),
                NumberDenick.parse("Victim was Nicked_1's final #1,234. FINAL KILL!"));
        assertEquals(new NumberDenick.Counted(Counter.FINALS, "Killer", 7),
                NumberDenick.parse("  Victim was Killer's final #7. FINAL KILL!  "));
    }

    @Test
    public void numberedBedDestructionNamesTheBreakerAndTheirCount() {
        assertEquals(new NumberDenick.Counted(Counter.BEDS, "Breaker", 512),
                NumberDenick.parse("BED DESTRUCTION > Red Bed was bed #512 destroyed by Breaker!"));
        assertEquals(new NumberDenick.Counted(Counter.BEDS, "Breaker", 2048),
                NumberDenick.parse("Blue bed was bed #2,048 destroyed by Breaker!"));
    }

    @Test
    public void otherKillAndBedMessagesAreIgnored() {
        for (String message : Arrays.asList(
                "Victim was killed by Killer. FINAL KILL!",
                "BED DESTRUCTION > Red Bed was destroyed by Breaker!",
                "Killer: Victim was Killer's final #3. FINAL KILL!",
                "Victim was Killer's final #. FINAL KILL!",
                "Victim was Killer's final #99999999999. FINAL KILL!",
                "")) {
            assertNull(message, NumberDenick.parse(message));
        }
    }

    @Test
    public void oneExactMatchInBothLookupsResolvesTheNick() {
        NumberDenick.Result result = NumberDenick.match(
                Arrays.asList(new Candidate("RealName", 0), new Candidate("Other", 0), new Candidate("Third", 2)),
                Arrays.asList(new Candidate("realname", 0), new Candidate("Other", 1)),
                10);

        assertEquals("RealName", result.exact());
        assertEquals(Arrays.asList(
                new NumberDenick.Match("RealName", 0, 0),
                new NumberDenick.Match("Other", 0, 1)), result.close());
    }

    @Test
    public void severalExactMatchesStayUnresolvedAndAreListed() {
        List<Candidate> both = Arrays.asList(new Candidate("One", 0), new Candidate("Two", 0));

        NumberDenick.Result result = NumberDenick.match(both, both, 10);

        assertNull(result.exact());
        assertEquals(2, result.close().size());
    }

    @Test
    public void closeMatchesAreSortedByTotalDistanceAndCapped() {
        NumberDenick.Result result = NumberDenick.match(
                Arrays.asList(new Candidate("Far", 4), new Candidate("Near", 1), new Candidate("Mid", 2)),
                Arrays.asList(new Candidate("Far", 4), new Candidate("Near", 0), new Candidate("Mid", 1)),
                2);

        assertNull(result.exact());
        assertEquals(Arrays.asList(
                new NumberDenick.Match("Near", 1, 0),
                new NumberDenick.Match("Mid", 2, 1)), result.close());
    }

    @Test
    public void noSharedCandidateGivesNoMatch() {
        NumberDenick.Result result = NumberDenick.match(
                Collections.singletonList(new Candidate("A", 0)),
                Collections.singletonList(new Candidate("B", 0)),
                10);

        assertNull(result.exact());
        assertEquals(Collections.emptyList(), result.close());
    }

    @Test
    public void singleCounterLookupsListClosestFirstWithoutDuplicates() {
        List<Candidate> closest = NumberDenick.closestFirst(Arrays.asList(
                new Candidate("B", 3), new Candidate("A", 0), new Candidate("b", 1), new Candidate("C", 5)), 2);

        assertEquals(Arrays.asList(new Candidate("A", 0), new Candidate("b", 1)), closest);
    }
}
