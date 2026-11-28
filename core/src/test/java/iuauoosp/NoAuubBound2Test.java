// SPDX-License-Identifier: MIT
package iuauoosp;

import iuauoosp.bound.NoAuubBound1;
import iuauoosp.bound.NoAuubBound2;
import iuauoosp.index.PositionDictionary;
import iuauoosp.instrument.Counters;
import iuauoosp.instrument.PhaseTimer;
import iuauoosp.miner.IuooMiner;
import iuauoosp.miner.MinerConfig;
import iuauoosp.model.Constraints;
import iuauoosp.model.Occurrence;
import iuauoosp.model.Pattern;
import iuauoosp.model.QDatabase;
import iuauoosp.model.QSequence;
import iuauoosp.occurrence.Carrier;
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.select.WmnosWindowDP;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Candidate 2 must be safe for every extension, must never exceed Candidate 1,
 * and must leave the mined result untouched.
 *
 * <p>The domination check is worth its own assertion: it is a consequence of the
 * proof rather than an observation, so a run where Candidate 2 came out larger
 * would mean the proof and the code have parted ways, not that this database is
 * unusual.
 */
class NoAuubBound2Test {

    private record Setting(Constraints constraints, int alphabet, int maxLength) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 8), 2, 3),
            new Setting(new Constraints(0, 1, 2, 4), 2, 3),
            new Setting(new Constraints(0, 3, 3, 10), 3, 3),
            new Setting(new Constraints(0, 2, 4, 9), 2, 4),
            new Setting(new Constraints(0, 0, 2, 6), 2, 4));

    @Test
    void safeForEveryExtensionAndNeverLooserThanCandidateOne() {
        Random random = new Random(20260807L);
        int pairsChecked = 0;
        double sumRatioOne = 0;
        double sumRatioTwo = 0;
        int scored = 0;

        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 20; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet());
                PositionDictionary dictionary = PositionDictionary.build(db);
                NoAuubBound1 candidateOne = new NoAuubBound1(db);
                NoAuubBound2 candidateTwo = new NoAuubBound2(db);
                List<Pattern> patterns = allPatterns(setting.alphabet(), setting.maxLength());

                Map<Pattern, Double> exact = new HashMap<>();
                Map<Pattern, Double> one = new HashMap<>();
                Map<Pattern, Double> two = new HashMap<>();
                for (Pattern p : patterns) {
                    Carrier carrier =
                            enumerate(db, dictionary, setting.constraints().withoutMinSpan(), p);
                    Carrier occurrences =
                            enumerate(db, dictionary, setting.constraints(), p);
                    exact.put(p, exactAverageUtility(occurrences, setting.constraints(), p));
                    one.put(p, candidateOne.bound(p, carrier));
                    two.put(p, candidateTwo.bound(p, carrier));
                }

                for (Pattern p : patterns) {
                    assertTrue(two.get(p) <= one.get(p) + 1e-9,
                            () -> "Candidate 2 exceeded Candidate 1 for " + p
                                    + ": " + two.get(p) + " > " + one.get(p));
                    if (exact.get(p) > 0) {
                        scored++;
                        sumRatioOne += one.get(p) / exact.get(p);
                        sumRatioTwo += two.get(p) / exact.get(p);
                    }
                    for (Pattern extension : patterns) {
                        if (!isPrefix(p, extension)) {
                            continue;
                        }
                        pairsChecked++;
                        assertTrue(exact.get(extension) <= two.get(p) + 1e-9,
                                () -> "Candidate 2 at " + p + " under-estimated AU(" + extension + ")");
                    }
                }
            }
        }
        assertTrue(pairsChecked > 5000);
        assertTrue(sumRatioTwo < sumRatioOne,
                "Candidate 2 is expected to be measurably tighter; if it is not, the "
                        + "pre-registered rule says to delete it rather than carry it");
    }

    @Test
    void selectingItLeavesTheResultUnchanged() {
        Random random = new Random(555L);
        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 4; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet());

                MinerConfig withOne = new MinerConfig();
                withOne.constraints = setting.constraints();
                withOne.k = 10;
                withOne.maxPatternLength = setting.maxLength();
                withOne.verifyBoundSafety = true;

                withOne.bound = MinerConfig.BoundKind.CANDIDATE_1;
                MinerConfig withTwo = withOne.copy();
                withTwo.bound = MinerConfig.BoundKind.CANDIDATE_2;

                Counters counters = new Counters();
                String two = new IuooMiner(db, withTwo, counters, new PhaseTimer()).mine().checksum();
                String one = new IuooMiner(db, withOne, new Counters(), new PhaseTimer())
                        .mine().checksum();
                assertEquals(one, two, "a tighter bound must prune faster, not differently");
                assertEquals(0, counters.boundSafetyViolations());
            }
        }
    }

    private static QDatabase randomDatabase(Random random, int alphabet) {
        Map<Integer, Double> external = new HashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0 + random.nextInt(9));
        }
        int sequenceCount = 1 + random.nextInt(3);
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < sequenceCount; i++) {
            int length = 6 + random.nextInt(6);
            int[] items = new int[length];
            double[] quantities = new double[length];
            for (int k = 0; k < length; k++) {
                items[k] = 1 + random.nextInt(alphabet);
                quantities[k] = 1 + random.nextInt(9);
            }
            sequences.add(new QSequence(i, items, quantities));
        }
        return new QDatabase("random", sequences, external);
    }

    private static List<Pattern> allPatterns(int alphabet, int maxLength) {
        List<Pattern> patterns = new ArrayList<>();
        for (int x = 1; x <= alphabet; x++) {
            patterns.add(new Pattern(x));
        }
        for (int length = 1; length < maxLength; length++) {
            List<Pattern> next = new ArrayList<>();
            for (Pattern p : patterns) {
                if (p.length() == length) {
                    for (int x = 1; x <= alphabet; x++) {
                        next.add(p.extend(x));
                    }
                }
            }
            patterns.addAll(next);
        }
        return patterns;
    }

    private static Carrier enumerate(QDatabase db, PositionDictionary dictionary,
                                     Constraints constraints, Pattern pattern) {
        OccurrenceEnumerator enumerator =
                new OccurrenceEnumerator(dictionary, constraints, true, new Counters());
        Carrier.Builder builder = new Carrier.Builder();
        for (QSequence s : db.sequences()) {
            builder.add(s.sequenceId(), enumerator.enumerate(pattern, s));
        }
        return builder.build();
    }

    private static double exactAverageUtility(Carrier occurrences,
                                              Constraints constraints, Pattern pattern) {
        WmnosWindowDP solver = new WmnosWindowDP(constraints);
        double total = 0;
        for (int i = 0; i < occurrences.size(); i++) {
            total += solver.select(occurrences.occurrences(i), false).totalUtility();
        }
        return total / pattern.length();
    }

    private static boolean isPrefix(Pattern shorter, Pattern longer) {
        if (longer.length() < shorter.length()) {
            return false;
        }
        for (int j = 0; j < shorter.length(); j++) {
            if (shorter.itemAt(j) != longer.itemAt(j)) {
                return false;
            }
        }
        return true;
    }
}
