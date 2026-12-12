package dev.omalauncher.system.xposed;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class ClockStyle {
    public static final String SYSTEM_UI = "com.android.systemui";
    public static final String GROUP = "oml_clock";
    public static final String BOLD = "bold";
    public static final String DATE = "date";

    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd.MM", Locale.ROOT);

    private final boolean bold;
    private final boolean date;

    ClockStyle(boolean bold, boolean date) {
        this.bold = bold;
        this.date = date;
    }

    CharSequence format(CharSequence time) {
        if ((!bold && !date) || time.length() == 0) return time;
        int end = time.length();
        SpannableStringBuilder result = new SpannableStringBuilder();
        if (date) result.append("\u2002").append(SHORT_DATE.format(LocalDate.now()));
        result.insert(0, time);
        if (bold) {
            result.setSpan(new StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (date) {
            result.setSpan(new RelativeSizeSpan(0.75f), end, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result;
    }
}
