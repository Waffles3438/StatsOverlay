package me.redth.statsoverlay.denick;

import me.redth.statsoverlay.denick.AuroraAPI.Candidate;
import me.redth.statsoverlay.denick.AuroraAPI.Counter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The chat parsing and candidate matching behind number denicking, without Minecraft or network access. */
public final class NumberDenick {
    // "<victim> was <killer>'s final #<n>. FINAL KILL!"
    private static final Pattern FINAL_KILL =
            Pattern.compile("^\\w{1,16} was (\\w{1,16})'s final #([\\d,]+)\\. FINAL KILL!$");
    // "BED DESTRUCTION > <team> Bed was bed #<n> destroyed by <player>!", with the prefix optional
    private static final Pattern BED_DESTRUCTION =
            Pattern.compile("^(?:BED DESTRUCTION > )?\\w+ [Bb]ed was bed #([\\d,]+) destroyed by (\\w{1,16})!$");

    private NumberDenick() {
    }

    /** A counter a player just reached, as announced in chat. */
    public record Counted(Counter counter, String player, int number) {
    }

    /** A candidate seen in both lookups. */
    public record Match(String name, int finalsDistance, int bedsDistance) {
        int total() {
            return finalsDistance + bedsDistance;
        }
    }

    /**
     * @param exact the one candidate matching both counters exactly, or null
     * @param close every candidate within range of both counters, closest first
     */
    public record Result(String exact, List<Match> close) {
    }

    /** Parses a color-stripped server chat line, or returns null if it isn't a numbered final or bed. */
    public static Counted parse(String message) {
        String line = message.trim();
        Matcher finalKill = FINAL_KILL.matcher(line);
        if (finalKill.matches()) {
            Integer number = number(finalKill.group(2));
            return number == null ? null : new Counted(Counter.FINALS, finalKill.group(1), number);
        }
        Matcher bed = BED_DESTRUCTION.matcher(line);
        if (bed.matches()) {
            Integer number = number(bed.group(1));
            return number == null ? null : new Counted(Counter.BEDS, bed.group(2), number);
        }
        return null;
    }

    private static Integer number(String digits) {
        try {
            return Integer.parseInt(digits.replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Intersects both lookups by name, ignoring case; at most {@code max} close matches are kept. */
    public static Result match(List<Candidate> finals, List<Candidate> beds, int max) {
        Map<String, Candidate> bedsByName = closestByName(beds);
        List<Match> both = new ArrayList<>();
        for (Candidate finalCandidate : closestByName(finals).values()) {
            Candidate bed = bedsByName.get(finalCandidate.name().toLowerCase(Locale.ROOT));
            if (bed != null) {
                both.add(new Match(finalCandidate.name(), finalCandidate.distance(), bed.distance()));
            }
        }
        both.sort(Comparator.comparingInt(Match::total).thenComparing(m -> m.name().toLowerCase(Locale.ROOT)));

        List<Match> exact = both.stream().filter(m -> m.total() == 0).toList();
        String single = exact.size() == 1 ? exact.get(0).name() : null;
        return new Result(single, List.copyOf(both.subList(0, Math.min(max, both.size()))));
    }

    /** Sorts one lookup closest first, for /dn fk and /dn bb. */
    public static List<Candidate> closestFirst(List<Candidate> candidates, int max) {
        List<Candidate> sorted = new ArrayList<>(closestByName(candidates).values());
        sorted.sort(Comparator.comparingInt(Candidate::distance).thenComparing(c -> c.name().toLowerCase(Locale.ROOT)));
        return List.copyOf(sorted.subList(0, Math.min(max, sorted.size())));
    }

    private static Map<String, Candidate> closestByName(List<Candidate> candidates) {
        Map<String, Candidate> byName = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            byName.merge(candidate.name().toLowerCase(Locale.ROOT), candidate,
                    (a, b) -> b.distance() < a.distance() ? b : a);
        }
        return byName;
    }
}
