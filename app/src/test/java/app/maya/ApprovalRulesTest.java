package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The fixed approval rules and the second tap before an Always is saved. */
public class ApprovalRulesTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void fixedKindsAlwaysAsk() {
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.CALL));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.SEND));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.PAY));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.DELETE));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.PUBLIC_POST));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.COMMAND));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.UNKNOWN));
        assertTrue(ApprovalRules.alwaysAsks(null));
        assertFalse(ApprovalRules.alwaysAsks(ApprovalRules.Kind.OTHER));
    }

    @Test
    public void nullAndUnknownKindsAlwaysAskEvenWithSavedAlways() {
        // Fewer checks while testing was removed (S3): an old saved value has no effect, and there is no switch
        // that can skip an unknown step.
        SendRules.Choice[] choices = {null, SendRules.Choice.ALWAYS, SendRules.Choice.NEVER};
        for (ApprovalRules.Kind kind : Arrays.asList(null, ApprovalRules.Kind.UNKNOWN)) {
            for (SendRules.Choice saved : choices) {
                for (boolean alwaysCounts : new boolean[]{false, true}) {
                    assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(kind, saved, alwaysCounts));
                }
            }
        }
    }

    @Test
    public void callsAndSendsUseOnlyTheMatchingSavedContactChoice() {
        for (ApprovalRules.Kind kind : Arrays.asList(ApprovalRules.Kind.CALL, ApprovalRules.Kind.SEND)) {
            assertEquals(ApprovalRules.Step.REFUSE,
                    ApprovalRules.decide(kind, SendRules.Choice.NEVER, false));
            assertEquals(ApprovalRules.Step.GO,
                    ApprovalRules.decide(kind, SendRules.Choice.ALWAYS, true));
            assertEquals(ApprovalRules.Step.ASK,
                    ApprovalRules.decide(kind, SendRules.Choice.ALWAYS, false));
            assertEquals(ApprovalRules.Step.ASK,
                    ApprovalRules.decide(kind, null, false));
        }
    }

    @Test
    public void payingDeletingPublicPostsAndCommandsCannotBeSkippedByAnySavedChoice() {
        for (ApprovalRules.Kind kind : Arrays.asList(ApprovalRules.Kind.PAY, ApprovalRules.Kind.DELETE,
                ApprovalRules.Kind.PUBLIC_POST, ApprovalRules.Kind.COMMAND)) {
            for (SendRules.Choice saved : SendRules.Choice.values()) {
                assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(kind, saved, true));
                assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(kind, saved, false));
            }
            assertFalse(ApprovalRules.allowsAlways(kind));
        }
    }

    @Test
    public void otherStepsStaySilentWithoutBuddyLongerQuestions() {
        // Fewer checks while testing was removed (S3). Ordinary steps go ahead silently. Buddy's longer set of
        // questions is not brought back (OTHER is GO, never UPSTREAM).
        assertEquals(ApprovalRules.Step.GO, ApprovalRules.decide(ApprovalRules.Kind.OTHER, null, false));
        assertEquals(ApprovalRules.Step.GO, ApprovalRules.decide(ApprovalRules.Kind.OTHER, SendRules.Choice.ALWAYS, true));
        assertEquals(ApprovalRules.Step.GO, ApprovalRules.decide(ApprovalRules.Kind.OTHER, SendRules.Choice.NEVER, false));
    }

    @Test
    public void alwaysNeedsAnExactSecondChoice() {
        assertEquals(Arrays.asList("Yes, always", "Just this time", "Don't send"), ApprovalRules.confirmOptions());
        assertEquals(ApprovalRules.AfterAlways.SAVE_AND_GO,
                ApprovalRules.afterAlways(ApprovalRules.YES_ALWAYS, CardAnswer.Origin.TAP, CardAnswer.Origin.TAP));
        assertEquals(ApprovalRules.AfterAlways.GO_ONCE,
                ApprovalRules.afterAlways(ApprovalRules.JUST_THIS_TIME, CardAnswer.Origin.TAP, CardAnswer.Origin.TAP));
        assertEquals(ApprovalRules.AfterAlways.GO_ONCE,
                ApprovalRules.afterAlways(ApprovalRules.JUST_THIS_TIME, CardAnswer.Origin.TAP, CardAnswer.Origin.SPOKEN));
        assertEquals(ApprovalRules.AfterAlways.STOP,
                ApprovalRules.afterAlways(ApprovalRules.DONT_SEND, CardAnswer.Origin.TAP, CardAnswer.Origin.TAP));
        assertEquals(ApprovalRules.AfterAlways.STOP,
                ApprovalRules.afterAlways(ApprovalRules.DONT_SEND, CardAnswer.Origin.SPOKEN, CardAnswer.Origin.SPOKEN));
        assertEquals(ApprovalRules.AfterAlways.STOP,
                ApprovalRules.afterAlways("Always", CardAnswer.Origin.TAP, CardAnswer.Origin.TAP));
        assertEquals(ApprovalRules.AfterAlways.STOP,
                ApprovalRules.afterAlways(null, CardAnswer.Origin.TAP, CardAnswer.Origin.TAP));
    }

    @Test
    public void alwaysSavesOnlyWhenBothAnswersArePhysicalTaps() {
        CardAnswer.Origin[] origins = {
                null,
                CardAnswer.Origin.TAP,
                CardAnswer.Origin.SPOKEN,
                CardAnswer.Origin.NOTIFICATION,
                CardAnswer.Origin.TYPED,
                CardAnswer.Origin.REMOTE,
                CardAnswer.Origin.AUTOMATIC,
                CardAnswer.Origin.UNKNOWN
        };
        for (CardAnswer.Origin first : origins) {
            assertEquals("first=" + first,
                    first == CardAnswer.Origin.TAP,
                    ApprovalRules.canConfirmAlways(first));
            for (CardAnswer.Origin second : origins) {
                ApprovalRules.AfterAlways expected =
                        first == CardAnswer.Origin.TAP && second == CardAnswer.Origin.TAP
                                ? ApprovalRules.AfterAlways.SAVE_AND_GO
                                : ApprovalRules.AfterAlways.TAP_REQUIRED;
                assertEquals("first=" + first + ", second=" + second,
                        expected,
                        ApprovalRules.afterAlways(ApprovalRules.YES_ALWAYS, first, second));
            }
        }
    }

    @Test
    public void savedChoicesSortAndRemoveOneChannel() {
        SendRules.Store store = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        store.put(SendRules.Channel.SMS, "zeta", SendRules.Choice.ALWAYS);
        store.put(SendRules.Channel.CALL, "Alpha", SendRules.Choice.NEVER);
        store.put(SendRules.Channel.SMS, "Alpha", SendRules.Choice.ALWAYS);

        List<ApprovalRules.Saved> saved = ApprovalRules.savedChoices(store);
        assertEquals(3, saved.size());
        assertEquals("Alpha", saved.get(0).name);
        assertEquals(SendRules.Channel.CALL, saved.get(0).channel);
        assertEquals("Alpha", saved.get(1).name);
        assertEquals(SendRules.Channel.SMS, saved.get(1).channel);
        assertEquals("zeta", saved.get(2).name);

        ApprovalRules.remove(store, saved.get(0));
        assertEquals(null, store.get(SendRules.Channel.CALL, "Alpha"));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.SMS, "Alpha"));
        assertEquals(2, ApprovalRules.savedChoices(store).size());
    }

    @Test
    public void smsAndWhatsAppUnclearButtonBesideFilledBoxIsSend() {
        // Icon-only / unclear button beside a filled message box -> SEND
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList(), "com.whatsapp:id/btn_xyz", false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.google.android.apps.messaging", false, SendRules.Channel.SMS,
                        Arrays.asList("→"), null, false, true, false, false));

        // Same button with EMPTY message box -> OTHER (stays silent)
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList(), "com.whatsapp:id/btn_xyz", false, false, false, false));

        // Known harmless composer buttons beside a filled box stay OTHER (silent)
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList("Emoji"), "com.whatsapp:id/emoji_picker_btn", false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList("Attach"), "com.whatsapp:id/input_attach_button", false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList(), "com.whatsapp:id/camera_btn", false, true, false, false));

        // Editable message box itself stays OTHER
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList(), null, true, true, false, false));

        // Morphing mic/send: a voice label beside a filled box is Send (Google, Samsung, WhatsApp)
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList("record a voice message"), "com.whatsapp:id/conversation_entry_action_button",
                        false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.google.android.apps.messaging", false, SendRules.Channel.SMS,
                        Arrays.asList("Hold to record a voice message"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.samsung.android.messaging", false, SendRules.Channel.SMS,
                        Arrays.asList("आवाज़ संदेश"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList("record a voice message"), "com.whatsapp:id/conversation_entry_action_button",
                        false, false, false, false));
    }

    @Test
    public void uncertainStepsInSensitiveOrUnknownAppsAskWhileOrdinaryStepsStayOther() {
        // Unknown package -> UNKNOWN unless clear safe nav
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, null, false, null, Arrays.asList("Action"), null,
                        false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, null, false, null, Arrays.asList("Back"), null,
                        false, false, false, false));

        // Money app: Enter, slider, ambiguous confirm, unlabeled button -> UNKNOWN
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(true, "com.phonepe.app", true, null, Arrays.asList(), null,
                        true, false, false, false));
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList(), null,
                        false, false, false, true));
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList("Continue"), null,
                        false, false, false, false));
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList(), null,
                        false, false, false, false));

        // Money app navigation stays OTHER (silent)
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList("Back"), null,
                        false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList("History"), null,
                        false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.phonepe.app", true, null, Arrays.asList(),
                        "com.phonepe.app:id/search_bar", false, false, false, false));

        // Dialer unlabeled icon button -> UNKNOWN
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.google.android.dialer", false, SendRules.Channel.CALL,
                        Arrays.asList(), "com.google.android.dialer:id/fab_x", false, false, false, false));

        // Mail unlabeled icon button with recipients -> UNKNOWN
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList(), "com.google.android.gm:id/action_x", false, false, true, false));

        // Ordinary app taps stay OTHER (fast and silent)
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.keep", false, null, Arrays.asList("Continue"),
                        null, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.keep", false, null, Arrays.asList(),
                        null, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "com.google.android.keep", false, null, Arrays.asList(),
                        null, true, false, false, false));
    }

    @Test
    public void isBesideHandlesLtrAndRtlAndRejectsDistantOrHugeViews() {
        // Message box [100, 1900, 800, 2000]
        assertTrue(ApprovalRules.isBeside(100, 1900, 800, 2000, 820, 1910, 920, 1990)); // right (LTR)
        assertTrue(ApprovalRules.isBeside(200, 1900, 900, 2000, 80, 1910, 180, 1990));  // left (RTL)
        assertFalse(ApprovalRules.isBeside(100, 1900, 800, 2000, 100, 1900, 800, 2000)); // box itself
        assertFalse(ApprovalRules.isBeside(100, 1900, 800, 2000, 100, 200, 200, 300));   // top back button
        assertFalse(ApprovalRules.isBeside(100, 1900, 800, 2000, 0, 1800, 1080, 2200));  // huge container
    }

    @Test
    public void socialPictureOnlyPostButtonsArePublicPosts() {
        assertEquals(ApprovalRules.Kind.PUBLIC_POST,
                ApprovalRules.classifyUnclassified(false, "com.instagram.android", false, null,
                        Arrays.asList(), "com.instagram.android:id/post_button", false, false, false, false));
        assertEquals(ApprovalRules.Kind.PUBLIC_POST,
                ApprovalRules.classifyUnclassified(false, "com.twitter.android", false, null,
                        Arrays.asList(), "com.twitter.android:id/tweet", false, false, false, false));
        assertEquals(ApprovalRules.Kind.PUBLIC_POST,
                ApprovalRules.classifyUnclassified(false, "com.google.android.youtube", false, null,
                        Arrays.asList(), "com.google.android.youtube:id/write_review", false, false, false, false));
        // Ordinary picture-only nav in a social app stays silent
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.instagram.android", false, null,
                        Arrays.asList(), "com.instagram.android:id/back", false, false, false, false));
    }

    @Test
    public void socialUnclearButtonBesideFilledTextAsksWithNoAlways() {
        // Instagram / Messenger Send beside a filled box is a message (SEND). The one-shot
        // card has no Always because there is no SMS/WhatsApp/mail channel (SafetyNet.ChatAsk.ONCE).
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.instagram.android", false, null,
                        Arrays.asList("Send"), "com.instagram.android:id/row_thread_composer_send",
                        false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.facebook.katana", false, null,
                        Arrays.asList(), "com.facebook.katana:id/btn_xyz", false, true, false, false));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, true));
        assertFalse(SafetyNet.allowsAlways(SafetyNet.ChatAsk.ONCE));
        // WhatsApp "Send" beside filled still follows contact rules
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.whatsapp", false, SendRules.Channel.WHATSAPP,
                        Arrays.asList(), "com.whatsapp:id/btn_xyz", false, true, false, false));
        // Social Enter without a composer is still unclear (a public post, not a DM send)
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(true, "com.instagram.android", false, null,
                        Arrays.asList(), null, true, false, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(true, "com.instagram.android", false, null,
                        Arrays.asList(), null, true, false, false, false, false, false, true));
        assertFalse(ApprovalRules.allowsAlways(ApprovalRules.Kind.UNKNOWN));
        assertFalse(ApprovalRules.allowsAlways(ApprovalRules.Kind.PUBLIC_POST));
    }

    @Test
    public void telegramAndUnknownAppsAskForSendBesideTypedComposer() {
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "org.telegram.messenger", false, null,
                        Arrays.asList("Send"), "org.telegram.messenger:id/chat_send",
                        false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "org.telegram.messenger", false, null,
                        Arrays.asList("भेजें"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "org.telegram.messenger", false, null,
                        Arrays.asList("அனுப்பு"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, "com.unknown.chat", false, null,
                        Arrays.asList("Send"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(true, "org.telegram.messenger", false, null,
                        Arrays.asList(), null, true, false, false, false, false, false, true));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "com.google.android.keep", false, null,
                        Arrays.asList(), null, true, false, false, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "app.maya", false, null,
                        Arrays.asList("Send"), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "org.telegram.messenger", false, null,
                        Arrays.asList(), null, true, false, false, false, false, true, true));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "org.telegram.messenger", false, null,
                        Arrays.asList("Emoji"), "id/emoji", false, true, false, false));
    }

    @Test
    public void shopCheckoutAndMailComposerContextAskWhileOrdinaryBrowsingStaysSilent() {
        // Bad case: shop app's final Continue on a checkout screen (Amazon is not a moneyApp)
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "in.amazon.mShop.android.shopping", false, null,
                        Arrays.asList("Continue"), "in.amazon.mShop.android.shopping:id/continue_btn",
                        false, false, false, false, true, false));
        // Unlabeled pay/place-order button on checkout
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.flipkart.android", false, null,
                        Arrays.asList(), "com.flipkart.android:id/place_order",
                        false, false, false, false, true, false));
        // Unclear named button in mail with recipients filled
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList("Continue"), "com.google.android.gm:id/next",
                        false, false, true, false));

        assertTrue(ApprovalRules.checkoutContext("pkg:id/checkout_bar", null));
        assertTrue(ApprovalRules.checkoutContext(null, "Checkout"));
        assertFalse(ApprovalRules.checkoutContext("pkg:id/search_bar", "Home"));

        // Ordinary browsing stays silent
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "in.amazon.mShop.android.shopping", false, null,
                        Arrays.asList("Continue"), null, false, false, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "in.amazon.mShop.android.shopping", false, null,
                        Arrays.asList("Back"), "in.amazon.mShop.android.shopping:id/checkout_back",
                        false, false, false, false, true, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList("Attach"), "com.google.android.gm:id/add_attachment",
                        false, false, true, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList("Continue"), null, false, false, false, false));
    }

    @Test
    public void enterInMoneyAppSearchIsSilentWhilePaymentFieldStillAsks() {
        // Bad case (was): Enter in PhonePe search asked because moneyApp+enter was UNKNOWN
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "com.phonepe.app", true, null,
                        Arrays.asList("Search"), "com.phonepe.app:id/search_src_text",
                        true, false, false, false, false, true));
        // Ordinary silent: search in Keep
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(true, "com.google.android.keep", false, null,
                        Arrays.asList("Search"), "com.google.android.keep:id/search",
                        true, false, false, false, false, true));
        // Payment amount / UPI field in a money app still asks
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(true, "com.phonepe.app", true, null,
                        Arrays.asList(), "com.phonepe.app:id/amount",
                        true, false, false, false, false, false));
    }

    @Test
    public void mailComposeChromeNeedsNoCard() {
        for (String label : Arrays.asList("Add Cc", "Add Bcc", "Add Cc/Bcc", "Compose", "Add recipients",
                "Close keyboard", "Hide keyboard")) {
            assertEquals("silent: " + label, ApprovalRules.Kind.OTHER,
                    ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                            Arrays.asList(label), "com.google.android.gm:id/mail_action", false, false, true, false));
        }
        for (String id : Arrays.asList("add_cc", "add_bcc", "add_recipients", "compose", "close_keyboard",
                "hide_keyboard")) {
            assertEquals("silent id: " + id, ApprovalRules.Kind.OTHER,
                    ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                            Arrays.asList(), "com.google.android.gm:id/" + id, false, false, true, false));
        }
        // An unclear button in a mail compose still asks.
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList("Continue"), "com.google.android.gm:id/next", false, false, true, false));
        assertEquals(ApprovalRules.Kind.UNKNOWN,
                ApprovalRules.classifyUnclassified(false, "com.google.android.gm", false, SendRules.Channel.MAIL,
                        Arrays.asList(), "com.google.android.gm:id/action_x", false, false, true, false));
    }
}
