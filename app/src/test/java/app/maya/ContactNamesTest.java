package app.maya;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The contacts permission is asked for once in a task. */
public class ContactNamesTest {

    @After
    public void resetTaskAsk() {
        ContactNames.clearAskedForTests();
        McpServer.CALLER_RUN.remove();
    }

    @Test
    public void twoRequestsOnTwoThreadsShareAskedWhenSameRun() throws Exception {
        final CountDownLatch marked = new CountDownLatch(1);
        final AtomicBoolean otherSaw = new AtomicBoolean(false);
        Thread t1 = new Thread(() -> {
            McpServer.CALLER_RUN.set("run-shared");
            ContactNames.markAskedThisTask();
            marked.countDown();
        });
        Thread t2 = new Thread(() -> {
            try {
                if (!marked.await(2, TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            McpServer.CALLER_RUN.set("run-shared");
            otherSaw.set(ContactNames.askedThisTask());
        });
        t1.start();
        t2.start();
        t1.join(3000);
        t2.join(3000);
        assertTrue(otherSaw.get());
    }

    @Test
    public void twoRequestsOnTwoThreadsKeepAskedSeparateWhenRunsDiffer() throws Exception {
        final CountDownLatch marked = new CountDownLatch(1);
        final AtomicBoolean otherSaw = new AtomicBoolean(true);
        Thread t1 = new Thread(() -> {
            McpServer.CALLER_RUN.set("run-a");
            ContactNames.markAskedThisTask();
            marked.countDown();
        });
        Thread t2 = new Thread(() -> {
            try {
                if (!marked.await(2, TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            McpServer.CALLER_RUN.set("run-b");
            otherSaw.set(ContactNames.askedThisTask());
        });
        t1.start();
        t2.start();
        t1.join(3000);
        t2.join(3000);
        assertFalse(otherSaw.get());
    }

    @Test
    public void askedKeyedByCallerRunElseChatElseTenMinutes() {
        ContactNames.setAskedNowForTests(1_000L);
        McpServer.CALLER_RUN.set("run-a");
        McpServer.CALLER_CHAT.set("chat-1");
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        McpServer.CALLER_RUN.set("run-b");
        assertFalse(ContactNames.askedThisTask());
        McpServer.CALLER_RUN.remove();
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        McpServer.CALLER_CHAT.set("chat-2");
        assertFalse(ContactNames.askedThisTask());
        McpServer.CALLER_CHAT.remove();
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        ContactNames.setAskedNowForTests(1_000L + 10 * 60 * 1000L);
        assertFalse(ContactNames.askedThisTask());
    }

    @Test
    public void askedThisTaskDoesNotAskAgain() {
        McpServer.CALLER_RUN.set("run-s2");
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
    }
}
