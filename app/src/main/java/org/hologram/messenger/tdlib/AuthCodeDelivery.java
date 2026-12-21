package org.hologram.messenger.tdlib;

final class AuthCodeDelivery {
    static String message(String type) {
        if ("authenticationCodeTypeTelegramMessage".equals(type))
            return "The code was sent to Telegram on another signed-in device.";
        if ("authenticationCodeTypeSms".equals(type) || "authenticationCodeTypeSmsWord".equals(type)
                || "authenticationCodeTypeSmsPhrase".equals(type))
            return "The code was sent by SMS.";
        if ("authenticationCodeTypeCall".equals(type))
            return "Telegram will call and tell you the code.";
        if ("authenticationCodeTypeMissedCall".equals(type))
            return "Enter the last digits of the number that calls you.";
        if ("authenticationCodeTypeFragment".equals(type))
            return "The code is available through Fragment.";
        return "Enter the code sent by Telegram. Check your other signed-in devices.";
    }
}
