package kr.musicletter.app.common;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** 시간 규칙: 저장은 UTC, 화면·하루 경계는 KST(쿼터만 태평양 시간). */
public final class Times {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy년 M월 d일 a h:mm", Locale.KOREAN);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy년 M월 d일", Locale.KOREAN);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("M월 d일 a h:mm", Locale.KOREAN);
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN);
    private static final DateTimeFormatter INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final DateTimeFormatter ISO_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private Times() {
    }

    public static String full(Instant t) {
        return t == null ? "" : FULL.format(t.atZone(KST));
    }

    public static String date(Instant t) {
        return t == null ? "" : DATE.format(t.atZone(KST));
    }

    public static String shortDateTime(Instant t) {
        return t == null ? "" : SHORT.format(t.atZone(KST));
    }

    public static String monthDay(Instant t) {
        return t == null ? "" : MONTH_DAY.format(t.atZone(KST));
    }

    /** 말로 하는 시각(KST): "0시", "새벽 2시", "오전 9시", "낮 12시", "오후 3시", "저녁 8시", "밤 11시 30분". */
    public static String spokenTime(Instant t) {
        if (t == null) {
            return "";
        }
        LocalDateTime k = LocalDateTime.ofInstant(t, KST);
        int h = k.getHour();
        String hour = h == 0 ? "0시"
                : h < 6 ? "새벽 " + h + "시"
                : h < 12 ? "오전 " + h + "시"
                : h == 12 ? "낮 12시"
                : h < 18 ? "오후 " + (h - 12) + "시"
                : h < 21 ? "저녁 " + (h - 12) + "시"
                : "밤 " + (h - 12) + "시";
        return k.getMinute() == 0 ? hour : hour + " " + k.getMinute() + "분";
    }

    /** "방금", "5분 전", "3시간 전", "어제", "10월 5일". */
    public static String relative(Instant t, Instant now) {
        if (t == null) {
            return "";
        }
        Duration d = Duration.between(t, now);
        if (d.isNegative() || d.toMinutes() < 1) {
            return "방금";
        }
        if (d.toMinutes() < 60) {
            return d.toMinutes() + "분 전";
        }
        if (d.toHours() < 24) {
            return d.toHours() + "시간 전";
        }
        LocalDate day = LocalDate.ofInstant(t, KST);
        LocalDate today = LocalDate.ofInstant(now, KST);
        if (day.plusDays(1).equals(today)) {
            return "어제";
        }
        return day.getYear() == today.getYear() ? MONTH_DAY.format(day) : DATE.format(day);
    }

    /** datetime-local 입력값(KST). */
    public static String toInputValue(Instant t) {
        return t == null ? "" : INPUT.format(t.atZone(KST));
    }

    /** datetime-local 입력값(KST)을 Instant로. 형식이 틀리면 null. */
    public static Instant parseInput(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.strip(), INPUT).atZone(KST).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static LocalDate kstDate(Instant t) {
        return LocalDate.ofInstant(t, KST);
    }

    public static Instant startOfKstDay(LocalDate day) {
        return day.atStartOfDay(KST).toInstant();
    }

    public static String dayKey(LocalDate day) {
        return ISO_DAY.format(day);
    }

    public static String duration(Integer seconds) {
        if (seconds == null || seconds <= 0) {
            return "";
        }
        int h = seconds / 3600;
        int m = (seconds % 3600) / 60;
        int s = seconds % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%d:%02d", m, s);
    }
}
