package org.hologram.messenger.tdlib;

public final class AuthCodeDeliveryTest {
    public static void main(String[] args) {
        check("authenticationCodeTypeTelegramMessage", "another signed-in device");
        check("authenticationCodeTypeSms", "SMS");
        check("authenticationCodeTypeCall", "call");
        check("authenticationCodeTypeMissedCall", "last digits");
        check("unknown", "other signed-in devices");
    }

    private static void check(String type, String expected) {
        if (!AuthCodeDelivery.message(type).contains(expected)) throw new AssertionError(type);
    }
}
