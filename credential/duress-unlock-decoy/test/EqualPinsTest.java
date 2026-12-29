// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import java.util.function.Supplier;

/** What the set-ups learn when a PIN is held against the decoy's or the second factor PIN (REB-150, REB-151). */
public final class EqualPinsTest {
    private static final LockscreenCredential PIN = new LockscreenCredential("1234", 3);
    private static int sFailed;

    private static AuthenticationResult answer(VerifyCredentialResponse response, boolean weaver) {
        final var result = new AuthenticationResult();
        result.response = response;
        result.usedWeaver = weaver;
        if (response.isMatched()) result.syntheticPassword = new SyntheticPassword();
        return result;
    }

    private static void expect(String what, String expected, Supplier<String> run) {
        String got;
        try {
            got = run.get();
        } catch (IllegalArgumentException e) {
            got = "in use";
        } catch (IllegalStateException e) {
            got = e.getCause() == null ? "not known" : "not known, with a cause that reaches the log";
        }
        if (!expected.equals(got)) {
            sFailed++;
            System.out.println("FAIL: " + what + ": " + got + ", expected " + expected);
        }
    }

    private static void decoy(String what, String expected, Supplier<AuthenticationResult> hardware) {
        final var service = new LockSettings();
        service.mSpManager.decoy = hardware;
        expect("the decoy's PIN, " + what, expected, () -> {
            service.refuseDecoyCredential(PIN);
            return "differs";
        });
    }

    private static void secondFactor(String what, String expected, IGateKeeperService gatekeeper) {
        final var service = new LockSettings();
        service.gatekeeper = gatekeeper;
        expect("the second factor PIN, " + what, expected,
                () -> service.isBiometricSecondFactorPin(null, PIN) ? "in use" : "differs");
    }

    public static void main(String[] args) {
        DecoyProfileState.sDecoy = new DecoyProfileState();
        for (boolean weaver : new boolean[] {true, false}) {
            final String by = weaver ? "Weaver: " : "Gatekeeper: ";
            decoy(by + "a match", "in use", () -> answer(VerifyCredentialResponse.OK, weaver));
            decoy(by + "a time-out", "not known", () -> answer(VerifyCredentialResponse.fromTimeout(1), weaver));
            decoy(by + "wrong", "differs", () -> answer(VerifyCredentialResponse.INCORRECT, weaver));
            decoy(by + "wrong, and a time-out from now on", "differs",
                    () -> answer(VerifyCredentialResponse.INCORRECT_AND_TIMEOUT, weaver));
        }
        decoy("Weaver: an error", "not known", () -> answer(VerifyCredentialResponse.OTHER_ERROR, true));
        // Gatekeeper's answer to a wrong PIN, and the answer to a candidate of another type.
        decoy("Gatekeeper: wrong or an error", "differs", () -> answer(VerifyCredentialResponse.OTHER_ERROR, false));
        decoy("an exception", "not known", () -> {
            throw new RuntimeException();
        });

        final var service = new LockSettings();
        service.decoyProtector = SyntheticPasswordManager.NULL_PROTECTOR_ID;
        service.mSpManager.decoy = () -> answer(VerifyCredentialResponse.OTHER_ERROR, false);
        expect("a decoy without a credential", "differs, not asked", () -> {
            service.refuseDecoyCredential(PIN);
            return service.mSpManager.questions == 0 ? "differs, not asked" : "differs, asked";
        });
        DecoyProfileState.sDecoy = null;
        decoy("no decoy", "differs", () -> answer(VerifyCredentialResponse.OK, true));

        secondFactor("a match", "in use", (u, c, h, p) -> new GateKeeperResponse(GateKeeperResponse.RESPONSE_OK));
        secondFactor("a time-out", "not known", (u, c, h, p) -> new GateKeeperResponse(GateKeeperResponse.RESPONSE_RETRY));
        secondFactor("wrong", "differs", (u, c, h, p) -> new GateKeeperResponse(GateKeeperResponse.RESPONSE_ERROR));
        secondFactor("Gatekeeper is gone", "not known", (u, c, h, p) -> {
            throw new RemoteException();
        });
        System.out.println(sFailed == 0 ? "OK" : sFailed + " failed");
        System.exit(sFailed == 0 ? 0 : 1);
    }
}
