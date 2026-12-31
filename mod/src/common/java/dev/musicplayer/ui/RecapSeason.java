package dev.musicplayer.ui;

import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.TreeSet;
import java.util.Comparator;

final class RecapSeason {
    // 2027 is the first full year of local listening history.
    private static final int FIRST_RECAP_YEAR = 2027;

    static int year(LocalDate date) {
        if (date.getYear() < FIRST_RECAP_YEAR || date.getMonth() != Month.DECEMBER) return 0;
        return date.getYear();
    }

    static List<Integer> available(int current, List<Integer> history) {
        var years = new TreeSet<Integer>(Comparator.reverseOrder());
        years.add(current);
        for (int year : history) {
            if (year >= FIRST_RECAP_YEAR && year < current) years.add(year);
        }
        return List.copyOf(years);
    }
}
