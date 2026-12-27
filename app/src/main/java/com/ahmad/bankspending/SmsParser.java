package com.ahmad.bankspending;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * يحلّل رسالة بنكية واحدة من الراجحي أو STC Bank فقط:
 * خصم/تحويل مكتمل = صرف، إيداع وارد = وارد.
 * رمز التحقق OTP ورسالة تأكيد العملية قبل التنفيذ ورسالة الرصيد فقط تُستبعد.
 * يستخرج اسم المتجر/الجهة من نص الرسالة إن وُجد، وإلا «جهة غير مذكورة في الرسالة».
 */
public final class SmsParser {

    public static final int IGNORE = 0;
    public static final int DEBIT = 1;
    public static final int CREDIT = 2;

    public static final String NO_MERCHANT = "جهة غير مذكورة في الرسالة";

    public static final class Result {
        public final int type;
        public final double amount;
        public final String bank;
        public final String merchant;
        public final String category;

        Result(int type, double amount, String bank, String merchant, String category) {
            this.type = type;
            this.amount = amount;
            this.bank = bank;
            this.merchant = merchant;
            this.category = category;
        }
    }

    private static final Pattern AMOUNT_AFTER_CURRENCY = Pattern.compile(
            "(?:SAR|SR|ر\\.س|ريال)\\s*[:：]?\\s*([0-9][0-9,]*\\.?[0-9]{0,2})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT_BEFORE_CURRENCY = Pattern.compile(
            "([0-9][0-9,]*\\.?[0-9]{0,2})\\s*(?:SAR|SR|ر\\.س|ريال)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT_AFTER_LABEL = Pattern.compile(
            "(?:المبلغ|مبلغ|amount)\\s*[:：]?\\s*([0-9][0-9,]*\\.?[0-9]{0,2})",
            Pattern.CASE_INSENSITIVE);

    private SmsParser() {
    }

    public static Result parse(String sender, String body) {
        if (body == null) {
            return new Result(IGNORE, 0, "", NO_MERCHANT, "أخرى");
        }
        String normalized = normalizeDigits(body);
        String from = sender == null ? "" : sender;
        String all = (from + " " + normalized).toLowerCase(Locale.ROOT);
        String text = normalized.toLowerCase(Locale.ROOT);

        if (containsAny(text, "otp", "رمز التحقق", "رمز التفعيل", "رمز التأكيد",
                "verification code", "confirmation code", "لا تشارك", "do not share",
                "كلمة المرور المؤقتة", "one-time", "one time password")) {
            return new Result(IGNORE, 0, "", NO_MERCHANT, "أخرى");
        }

        String bank = bankName(all);
        if (bank.isEmpty()) {
            return new Result(IGNORE, 0, "", NO_MERCHANT, "أخرى");
        }

        boolean completed = containsAny(text, "تم خصم", "تم الخصم", "تم تنفيذ",
                "تم التحويل", "تم تحويل", "بنجاح", "successfully", "completed");
        boolean pending = containsAny(text, "لتأكيد العملية", "تأكيد العملية",
                "هل تريد تأكيد", "يرجى التأكيد", "للموافقة على العملية",
                "confirm transaction", "confirm the transaction", "pending",
                "بانتظار التأكيد", "قيد التنفيذ", "لم يتم تنفيذ", "سيتم خصم",
                "سوف يتم خصم", "to confirm", "awaiting confirmation");
        if (pending && !completed) {
            return new Result(IGNORE, 0, bank, NO_MERCHANT, "أخرى");
        }

        double amount = findAmount(normalized);
        if (amount <= 0) {
            return new Result(IGNORE, 0, bank, NO_MERCHANT, "أخرى");
        }

        boolean credit = containsAny(text,
                "إيداع", "ايداع", "وارد", "حوالة واردة", "تحويل وارد", "راتب",
                "استرداد", "مبلغ مسترد", "تم استلام", "أضيف", "اضيف", "تم إضافة",
                "credit", "deposit", "received", "refund", "salary");
        boolean debit = containsAny(text,
                "خصم", "شراء", "سداد", "دفع", "سحب", "حوالة صادرة", "تحويل صادر",
                "تم تحويل", "تم التحويل", "عملية شراء", "نقاط بيع", "مدى",
                "debit", "purchase", "payment", "withdrawal", "pos", "transfer to");

        int type;
        if (credit && debit) {
            int creditAt = firstIndex(text, "إيداع", "ايداع", "وارد", "استرداد",
                    "credit", "deposit", "received", "refund");
            int debitAt = firstIndex(text, "خصم", "شراء", "سداد", "دفع", "سحب",
                    "debit", "purchase", "payment", "withdrawal");
            type = (creditAt >= 0 && (debitAt < 0 || creditAt < debitAt)) ? CREDIT : DEBIT;
        } else if (debit) {
            type = DEBIT;
        } else if (credit) {
            type = CREDIT;
        } else {
            return new Result(IGNORE, 0, bank, NO_MERCHANT, "أخرى");
        }

        String merchant = extractMerchant(normalized, type);
        return new Result(type, amount, bank, merchant, guessCategory(text, merchant));
    }

    static String bankName(String allLower) {
        if (containsAny(allLower, "rajhi", "الراجحي", "alrajhi")) {
            return "الراجحي";
        }
        if (containsAny(allLower, "stc bank", "stcbank", "بنك stc", "بنك اس تي سي",
                "stc pay", "stcpay")) {
            return "STC Bank";
        }
        return "";
    }

    static String normalizeDigits(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '٠' && c <= '٩') {
                out.append((char) ('0' + (c - '٠')));
            } else if (c == '٫') {
                out.append('.');
            } else if (c == '٬') {
                out.append(',');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    static double findAmount(String body) {
        double value = match(AMOUNT_AFTER_CURRENCY, body);
        if (value > 0) {
            return value;
        }
        value = match(AMOUNT_BEFORE_CURRENCY, body);
        if (value > 0) {
            return value;
        }
        return match(AMOUNT_AFTER_LABEL, body);
    }

    private static double match(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body);
        while (matcher.find()) {
            int from = Math.max(0, matcher.start() - 20);
            String before = body.substring(from, matcher.start()).toLowerCase(Locale.ROOT);
            if (before.contains("رصيد") || before.contains("balance")) {
                continue;
            }
            try {
                double value = Double.parseDouble(matcher.group(1).replace(",", ""));
                if (value > 0) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    static String extractMerchant(String body, int type) {
        String[] markers = type == CREDIT
                ? new String[]{"من حساب", "من", "from"}
                : new String[]{"لدى", "عند", "إلى حساب", "الى حساب", "إلى", "الى",
                        "merchant", "at"};
        String best = null;
        int bestAt = Integer.MAX_VALUE;
        String lower = body.toLowerCase(Locale.ROOT);
        for (String marker : markers) {
            String m = marker.toLowerCase(Locale.ROOT);
            int at = lower.indexOf(m);
            while (at >= 0) {
                String candidate = cleanMerchant(body.substring(at + marker.length()));
                if (candidate != null && at < bestAt) {
                    best = candidate;
                    bestAt = at;
                    break;
                }
                at = lower.indexOf(m, at + 1);
            }
        }
        return best == null ? NO_MERCHANT : best;
    }

    private static String cleanMerchant(String tail) {
        String s = tail.trim();
        s = s.replaceFirst("^[:：\\-–—\\s]+", "");
        String[] stops = {"\n", "،", ",", "؛", ";", ".", " بتاريخ", " في ", " الرصيد",
                " رصيد", " مبلغ", " بمبلغ", " رقم", " حسابك", " بطاقة", " on ",
                " balance", " amount", " ref", " SAR", " ر.س"};
        int cut = s.length();
        String lower = s.toLowerCase(Locale.ROOT);
        for (String stop : stops) {
            int at = lower.indexOf(stop.toLowerCase(Locale.ROOT));
            if (at >= 0 && at < cut) {
                cut = at;
            }
        }
        s = s.substring(0, cut).trim();
        s = s.replaceFirst("\\s+(في|من|إلى|الى)$", "").trim();
        if (s.length() < 2 || s.length() > 60) {
            return null;
        }
        if (!s.matches(".*[\\p{L}].*")) {
            return null;
        }
        String low = s.toLowerCase(Locale.ROOT);
        if (containsAny(low, "رصيد", "حسابك", "بطاقتك", "عملية", "مبلغ")) {
            return null;
        }
        return s;
    }

    static String guessCategory(String text, String merchant) {
        String all = text + " " + merchant.toLowerCase(Locale.ROOT);
        if (containsAny(all, "بنزين", "محطة", "وقود", "petrol", "fuel")) {
            return "سيارة";
        }
        if (containsAny(all, "مطعم", "كافيه", "قهوة", "restaurant", "cafe")) {
            return "طعام";
        }
        if (containsAny(all, "كهرباء", "مياه", "فاتورة", "سداد", "bill")) {
            return "فواتير";
        }
        if (containsAny(all, "تحويل", "حوالة", "transfer")) {
            return "تحويل";
        }
        if (containsAny(all, "سحب", "صراف", "atm", "withdrawal")) {
            return "سحب نقدي";
        }
        if (containsAny(all, "صيدلية", "مستشفى", "pharmacy")) {
            return "صحة";
        }
        if (containsAny(all, "أسواق", "اسواق", "متجر", "سوبر", "تسوق", "store", "market")) {
            return "تسوق";
        }
        if (containsAny(all, "راتب", "salary")) {
            return "راتب";
        }
        return "بنكي";
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static int firstIndex(String text, String... needles) {
        int best = -1;
        for (String needle : needles) {
            int at = text.indexOf(needle);
            if (at >= 0 && (best < 0 || at < best)) {
                best = at;
            }
        }
        return best;
    }
}
