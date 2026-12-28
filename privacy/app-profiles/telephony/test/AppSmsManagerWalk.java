// SPDX-License-Identifier: Apache-2.0
package com.android.internal.telephony;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.UserInfo;
import android.os.Bundle;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowSystemClock;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Who gets a text that holds the token of an app, on the real {@link AppSmsManager} (ADR-524, ADR-547, AP-REV-39, -44 to
 * -46): any order of requests of the same app in the owner, two slots and a Private Space, of the SMS switch, of time, of
 * removed slots and of requests that their app took back. Who waits for what is kept by this test and never asked of the
 * manager.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, manifest = Config.NONE,
        shadows = {AppSmsManagerWalk.Tokens.class, AppSmsManagerWalk.Texts.class})
public class AppSmsManagerWalk {
    private static final String APP = "app";
    private static final int OWNER = 0;
    private static final int SLOT = 10;
    private static final int OTHER_SLOT = 11;
    private static final int SPACE = 12;

    /** The token of a package is made from its name and its signature: the same for each user. */
    @Implements(PackageBasedTokenUtil.class)
    public static class Tokens {
        @Implementation
        public static String generateToken(Context context, String packageName) {
            return "token-of-" + packageName;
        }
    }

    @Implements(Telephony.Sms.Intents.class)
    public static class Texts {
        @Implementation
        public static SmsMessage[] getMessagesFromIntent(Intent intent) {
            final SmsMessage message = mock(SmsMessage.class);
            when(message.getMessageBody()).thenReturn(intent.getStringExtra("words"));
            return new SmsMessage[] {message};
        }
    }

    enum Event { ASK_OWNER, ASK_SLOT, ASK_OTHER_SLOT, ASK_SPACE, ASK_OWNER_NONCE, ASK_SLOT_NONCE,
        ASK_FOR_THE_OWNER, ASK_FOR_THE_SLOT, ASK_FOR_NOBODY, SMS_ON, SMS_OFF, REMOVE_SLOT, TAKE_BACK_SLOT, WAIT, TEXT, TEXT_WITH_ALL }

    private static final class Request {
        int user;
        /** The user whose app gets the answer: another one when the asking app was handed the intent. */
        int receiver;
        String token;
        boolean ofPackage;
        boolean late;
        boolean takenBack;
        int texts;
        int timeOuts;
    }

    private static final class Phone implements StateWalk.World<Event> {
        final Map<Integer, UserInfo> users = new TreeMap<>();
        final List<Integer> smsOn = new ArrayList<>();
        /** What waits, the newest last: one per user, as each has the one app. */
        final List<Request> waiting = new ArrayList<>();
        final List<Request> all = new ArrayList<>();
        final AppSmsManager manager;
        String wrong;

        Phone() {
            users.put(OWNER, new UserInfo(OWNER, "", null, 0, UserManager.USER_TYPE_FULL_SYSTEM));
            users.put(SLOT, new UserInfo(SLOT, "", null, 0, UserManager.USER_TYPE_PROFILE_APP_SLOT));
            users.put(OTHER_SLOT, new UserInfo(OTHER_SLOT, "", null, 0, UserManager.USER_TYPE_PROFILE_APP_SLOT));
            users.put(SPACE, new UserInfo(SPACE, "", null, 0, UserManager.USER_TYPE_PROFILE_PRIVATE));
            final UserManager userManager = mock(UserManager.class);
            when(userManager.getUserInfo(anyInt())).thenAnswer(i -> users.get((int) i.getArgument(0)));
            when(userManager.hasUserRestrictionForUser(eq(UserManager.DISALLOW_SMS), any(UserHandle.class))).thenAnswer(i -> {
                final int user = ((UserHandle) i.getArgument(1)).getIdentifier();
                // As the real one, which says of an unknown user that nothing is forbidden.
                return isSlot(user) && users.containsKey(user) && !smsOn.contains(user);
            });
            final AppOpsManager ops = mock(AppOpsManager.class);
            manager = new AppSmsManager(new ContextWrapper(RuntimeEnvironment.getApplication()) {
                @Override
                public Object getSystemService(String name) {
                    return Context.USER_SERVICE.equals(name) ? userManager
                            : Context.APP_OPS_SERVICE.equals(name) ? ops : super.getSystemService(name);
                }

                @Override
                public String getSystemServiceName(Class<?> type) {
                    return type == UserManager.class ? Context.USER_SERVICE : super.getSystemServiceName(type);
                }
            });
        }

        private static boolean isSlot(int user) {
            return user == SLOT || user == OTHER_SLOT;
        }

        private boolean gone(Request r) {
            return !users.containsKey(r.user) || !users.containsKey(r.receiver);
        }

        private boolean off(int user) {
            return isSlot(user) && !smsOn.contains(user);
        }

        private boolean mayReceive(Request r) {
            return !gone(r) && !off(r.user) && !off(r.receiver);
        }

        private boolean ask(int user, int receiver, boolean ofPackage) throws Exception {
            if (!users.containsKey(user) || !users.containsKey(receiver)) {
                return false;
            }
            final Request r = new Request();
            r.user = user;
            r.receiver = receiver;
            r.ofPackage = ofPackage;
            final PendingIntent intent = mock(PendingIntent.class);
            when(intent.getCreatorUserHandle()).thenReturn(UserHandle.of(receiver));
            doAnswer(i -> {
                if (r.takenBack || !users.containsKey(r.receiver)) {
                    throw new PendingIntent.CanceledException();
                }
                final int status = ((Intent) i.getArgument(2)).getIntExtra(SmsManager.EXTRA_STATUS, -1);
                if (status == SmsManager.RESULT_STATUS_SUCCESS) {
                    r.texts++;
                } else {
                    r.timeOuts++;
                }
                return null;
            }).when(intent).send(any(Context.class), anyInt(), any(Intent.class));
            ShadowBinder.setCallingUid(UserHandle.getUid(user, 10100));
            try {
                r.token = ofPackage ? manager.createAppSpecificSmsTokenWithPackageInfo(1, APP, null, intent)
                        : manager.createAppSpecificSmsToken(APP, intent);
            } finally {
                ShadowBinder.reset();
            }
            waiting.removeIf(other -> other.user == user);
            waiting.add(r);
            all.add(r);
            return true;
        }

        private void text(String words) {
            final List<Request> timedOut = new ArrayList<>();
            for (Request r : waiting) {
                if (r.late && r.ofPackage && mayReceive(r) && !r.takenBack) {
                    timedOut.add(r);
                }
            }
            waiting.removeIf(r -> r.late && r.ofPackage || gone(r));
            Request receiver = null;
            for (Request r : waiting) {
                if (words.contains(r.token) && mayReceive(r) && !r.takenBack) {
                    receiver = r;
                }
            }
            all.forEach(r -> r.texts = r.timeOuts = 0);

            final Intent intent = new Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).putExtras(new Bundle())
                    .putExtra("words", words);
            final boolean handled = manager.handleSmsReceivedIntent(intent);

            for (Request r : all) {
                final boolean off = off(r.user) || off(r.receiver);
                if (off && r.texts > 0) {
                    wrong = "a profile with SMS off gets a text";
                } else if (off && r.timeOuts > 0) {
                    wrong = "a profile with SMS off is told that time is up";
                } else if (r != receiver && r.texts > 0) {
                    wrong = "a text goes to an app that is not the last one to wait for it";
                } else if (r == receiver && r.texts != 1) {
                    wrong = "an app waits for a text that came and does not get it";
                } else if (r.timeOuts != (timedOut.contains(r) ? 1 : 0)) {
                    wrong = "an app is not told once that time is up";
                }
                if (wrong != null) {
                    return;
                }
            }
            if (handled != (receiver != null)) {
                wrong = handled ? "a text that no app got does not reach the owner" : "a text that an app got goes on";
            }
            waiting.remove(receiver);
        }

        @Override
        public boolean step(Event event) throws Exception {
            switch (event) {
                case ASK_OWNER:
                    return ask(OWNER, OWNER, true);
                case ASK_SLOT:
                    return ask(SLOT, SLOT, true);
                case ASK_OTHER_SLOT:
                    return ask(OTHER_SLOT, OTHER_SLOT, true);
                case ASK_SPACE:
                    return ask(SPACE, SPACE, true);
                case ASK_OWNER_NONCE:
                    return ask(OWNER, OWNER, false);
                case ASK_SLOT_NONCE:
                    return ask(SLOT, SLOT, false);
                case ASK_FOR_THE_OWNER:
                    // An app in the slot that holds an intent of an app of the owner.
                    return ask(SLOT, OWNER, true);
                case ASK_FOR_THE_SLOT:
                    // And the other way round.
                    return ask(OWNER, SLOT, true);
                case ASK_FOR_NOBODY:
                    // Nothing refuses a request without an intent: no text may bring the phone process down over it.
                    ShadowBinder.setCallingUid(UserHandle.getUid(SPACE, 10100));
                    try {
                        manager.createAppSpecificSmsToken(APP, null);
                    } finally {
                        ShadowBinder.reset();
                    }
                    waiting.removeIf(other -> other.user == SPACE);
                    return true;
                case SMS_ON:
                    return !smsOn.contains(SLOT) && smsOn.add(SLOT);
                case SMS_OFF:
                    return smsOn.remove((Integer) SLOT);
                case REMOVE_SLOT:
                    return users.remove(SLOT) != null;
                case TAKE_BACK_SLOT:
                    for (Request r : waiting) {
                        if (r.user == SLOT && !r.takenBack) {
                            r.takenBack = true;
                            return true;
                        }
                    }
                    return false;
                case WAIT:
                    ShadowSystemClock.advanceBy(Duration.ofMinutes(6));
                    waiting.forEach(r -> r.late = true);
                    return !waiting.isEmpty();
                case TEXT:
                    text("Your code is 123. token-of-" + APP);
                    return true;
                default: {
                    final StringBuilder words = new StringBuilder("Codes:");
                    waiting.forEach(r -> words.append(' ').append(r.token));
                    text(words.toString());
                    return true;
                }
            }
        }

        @Override
        public String broken() {
            return wrong;
        }

        /** How many requests the manager holds. */
        int held() throws Exception {
            final Field field = AppSmsManager.class.getDeclaredField("mRequests");
            field.setAccessible(true);
            return ((Map<?, ?>) field.get(manager)).size();
        }
    }

    @Test
    public void aTextGoesToTheAppThatMayHaveIt() {
        assertEquals(0, StateWalk.run(Phone::new, Arrays.asList(Event.values()), 1500, 12, Map.of()));
    }

    /** Runs the events and says what a text with the token of the app shows wrong. */
    private static String after(Event... events) throws Exception {
        final Phone phone = new Phone();
        for (Event event : events) {
            phone.step(event);
            if (phone.broken() != null) {
                break;
            }
        }
        return phone.broken();
    }

    /** AP-REV-39: also not one with its token, which waits for the switch. */
    @Test
    public void aSlotWithSmsOffGetsNoText() throws Exception {
        assertEquals(null, after(Event.ASK_SLOT, Event.TEXT, Event.SMS_ON, Event.TEXT));
    }

    /** AP-REV-44: the same app in a slot takes no text from the owner's. */
    @Test
    public void theOwnerKeepsItsTokenBesideASlot() throws Exception {
        assertEquals(null, after(Event.ASK_OWNER, Event.ASK_SLOT, Event.TEXT));
        assertEquals(null, after(Event.ASK_OWNER, Event.ASK_SLOT, Event.SMS_ON, Event.TEXT, Event.TEXT));
    }

    /** AP-REV-45: the end of the wait is sent on a received text, so it tells of one. */
    @Test
    public void noTimeOutReachesASlotWithSmsOff() throws Exception {
        assertEquals(null, after(Event.ASK_SLOT, Event.WAIT, Event.TEXT));
        assertEquals(null, after(Event.SMS_ON, Event.ASK_SLOT, Event.WAIT, Event.TEXT));
    }

    /** AP-REV-46: nothing of a removed slot stays, with a text that holds no token of it. */
    @Test
    public void noRequestOfARemovedSlotStays() throws Exception {
        for (Event ask : List.of(Event.ASK_SLOT, Event.ASK_SLOT_NONCE, Event.ASK_FOR_THE_OWNER, Event.ASK_FOR_THE_SLOT)) {
            final Phone phone = new Phone();
            phone.step(ask);
            assertEquals("held before", 1, phone.held());
            phone.step(Event.REMOVE_SLOT);
            phone.text("Hello");
            assertEquals("held after", 0, phone.held());
        }
    }

    /** AP-REV-46: a request that its app took back does not end the look for another. */
    @Test
    public void aRequestTakenBackHidesNoOther() throws Exception {
        assertEquals(null, after(Event.SMS_ON, Event.ASK_OWNER, Event.ASK_SLOT, Event.TAKE_BACK_SLOT, Event.TEXT));
    }
}
