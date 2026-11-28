// SPDX-License-Identifier: MIT
package iuauoosp;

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
import iuauoosp.occurrence.OccurrenceEnumerator;
import iuauoosp.occurrence.PatternJoin;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pattern join must produce exactly what full re-enumeration produces, including
 * list order, so that the two are interchangeable and the flag is a legitimate
 * ablation arm rather than a second method.
 */
class PatternJoinTest {

    private record Setting(Constraints constraints, int alphabet, int maxLength) {
    }

    private static final List<Setting> SETTINGS = List.of(
            new Setting(new Constraints(0, 2, 2, 8), 2, 4),
            new Setting(new Constraints(0, 3, 4, 10), 3, 4),
            new Setting(new Constraints(0, 0, 2, 6), 2, 4),
            // Non-zero gapMin, and minSpan above the shorter pattern lengths: the
            // setting where carrying occurrences instead of carriers would drop
            // tuples.
            new Setting(new Constraints(1, 4, 5, 12), 3, 4));

    @Test
    void joinReproducesFullEnumerationExactly() {
        Random random = new Random(20260807L);
        int compared = 0;

        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 25; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet(), 2, 10);
                PositionDictionary dictionary = PositionDictionary.build(db);
                PatternJoin join = new PatternJoin(dictionary, setting.constraints(), true, new Counters());
                OccurrenceEnumerator enumerator = new OccurrenceEnumerator(
                        dictionary, setting.constraints().withoutMinSpan(), true, new Counters());

                for (Pattern pattern : allPatterns(setting.alphabet(), setting.maxLength())) {
                    for (QSequence s : db.sequences()) {
                        List<Occurrence> joined =
                                join.seed(pattern.itemAt(0), s, db.externalUtility(pattern.itemAt(0)));
                        for (int j = 1; j < pattern.length(); j++) {
                            joined = join.join(joined, pattern.itemAt(j), s,
                                    db.externalUtility(pattern.itemAt(j)));
                        }
                        List<Occurrence> enumerated = enumerator.enumerate(pattern, s);
                        compared++;
                        assertEquals(describe(enumerated), describe(joined),
                                "join and re-enumeration disagree for " + pattern
                                        + " in sequence " + s.sequenceId());
                    }
                }
            }
        }
        assertTrue(compared > 2000);
    }

    /**
     * The carrier keeps tuples that the occurrence list would have filtered out,
     * which is the whole point: those tuples are the prefixes of longer
     * occurrences that do satisfy the span lower bound.
     */
    @Test
    void carrierKeepsPrefixesThatAreNotOccurrences() {
        Constraints constraints = new Constraints(0, 2, 5, 10);
        QDatabase db = new QDatabase("t",
                List.of(new QSequence(0, new int[]{1, 2, 1}, new double[]{2, 3, 4})),
                Map.of(1, 1.0, 2, 1.0));
        PositionDictionary dictionary = PositionDictionary.build(db);
        PatternJoin join = new PatternJoin(dictionary, constraints, true, new Counters());
        QSequence s = db.sequences().get(0);

        List<Occurrence> carrier = join.seed(1, s, 1.0);
        carrier = join.join(carrier, 2, s, 1.0);
        assertTrue(carrier.size() > 0, "the carrier of AB must not be empty");
        assertTrue(join.applyMinSpan(carrier, 2).isEmpty(),
                "no length-two tuple can reach a span of five, so AB has no occurrences");

        List<Occurrence> longer = join.join(carrier, 1, s, 1.0);
        assertEquals(1, longer.size(), "ABA must still be reachable through the carrier");
    }

    @Test
    void miningIsUnchangedByTheFlag() {
        Random random = new Random(4242L);
        for (Setting setting : SETTINGS) {
            for (int trial = 0; trial < 5; trial++) {
                QDatabase db = randomDatabase(random, setting.alphabet(), 6, 25);

                MinerConfig joined = new MinerConfig();
                joined.constraints = setting.constraints();
                joined.k = 10;
                joined.maxPatternLength = setting.maxLength();
                joined.usePatternJoin = true;

                MinerConfig enumerated = joined.copy();
                enumerated.usePatternJoin = false;

                String withJoin = new IuooMiner(db, joined, new Counters(), new PhaseTimer())
                        .mine().checksum();
                String withoutJoin = new IuooMiner(db, enumerated, new Counters(), new PhaseTimer())
                        .mine().checksum();
                assertEquals(withoutJoin, withJoin,
                        "pattern join must preserve the top-k set exactly");
            }
        }
    }

    private static String describe(List<Occurrence> occurrences) {
        StringBuilder sb = new StringBuilder();
        for (Occurrence o : occurrences) {
            sb.append(Arrays.toString(o.positions()))
              .append('=').append(String.format("%.6f", o.utility())).append(';');
        }
        return sb.toString();
    }

    private static QDatabase randomDatabase(Random random, int alphabet, int sequenceCount, int length) {
        Map<Integer, Double> external = new HashMap<>();
        for (int x = 1; x <= alphabet; x++) {
            external.put(x, 1.0 + random.nextInt(9));
        }
        List<QSequence> sequences = new ArrayList<>();
        for (int i = 0; i < sequenceCount; i++) {
            int len = length + random.nextInt(length);
            int[] items = new int[len];
            double[] quantities = new double[len];
            for (int k = 0; k < len; k++) {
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
}
