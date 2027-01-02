package app.maya;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 9: typed answer in the floating panel's main box must not stay (or come back from a kept draft). */
public class CardAnswerClearsPanelTest {
    @Test
    public void panelClearsBeforeAnsweringAndDropsTheKeptDraftOfTheAnswer() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java").replace("\r", "");
        int send = bubble.indexOf("private void send() {");
        int branch = bubble.indexOf("if ((changing || asking) && pendingConfirm != null && cardShownHere())", send);
        assertTrue("send has the card answer branch", branch > send);
        int next = bubble.indexOf("sentAt = SystemClock.uptimeMillis();", branch);
        String card = bubble.substring(branch, next);
        int clear = card.indexOf("putInput(\"\");");
        int answer = card.indexOf("answerQuestionWords(card, text, CardAnswer.Origin.TYPED)");
        assertTrue("box is cleared before answering", clear > 0 && answer > clear);
        assertTrue("an answer that was not taken puts the words back", card.contains("putInput(text);"));
        assertTrue("the answer's kept draft is cleared after sending",
                card.contains("ChatActivity.clearKeptDraft(answerChat.id)")
                        && card.contains("ChatActivity.flushKeptDrafts()"));
        assertFalse("the old branch must not only clear when accepted after the submission",
                card.contains("if (answerQuestionWords(card, text, CardAnswer.Origin.TYPED)) putInput(\"\");"));
    }

    @Test
    public void keptDraftRemovalDropsTheAnswerFromMemoryAndDiskStore() {
        final Map<String, String> disk = new HashMap<>();
        disk.put("chat1", "the old answer");
        ChatActivity.Kept.Store store = new ChatActivity.Kept.Store() {
            @Override public Map<String, String> loadAll() { return new HashMap<>(disk); }
            @Override public void remove(String id) { disk.remove(id); }
            @Override public void write(Map<String, String> batch) { disk.putAll(batch); }
            @Override public void scheduleFlush(Runnable flush) { }
            @Override public void cancelFlush(Runnable flush) { }
        };
        ChatActivity.Kept kept = new ChatActivity.Kept(store);
        assertEquals("the old answer", kept.get("chat1"));
        kept.remove("chat1");
        assertNull("the answered text is no longer a chat draft", kept.get("chat1"));
        assertNull(disk.get("chat1"));
    }
}
