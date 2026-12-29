package me.ddggdd135.slimeae.core.managers;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import me.ddggdd135.slimeae.core.managers.PinnedSession.Action;
import me.ddggdd135.slimeae.core.managers.PinnedSession.Edit;
import org.junit.jupiter.api.Test;

class PinnedSessionTest {
    @Test void viewersShareOneRequestAndEmptyResultsAreCached() {
        PinnedSession state = new PinnedSession();
        Object token = state.begin(0);
        assertNotNull(token);
        assertNull(state.begin(1));
        assertFalse(state.ready());
        assertTrue(state.accepts(token));
        assertTrue(state.finish(2, true).isEmpty());
        assertTrue(state.ready());
        assertFalse(state.accepts(token));
        assertNull(state.begin(TimeUnit.SECONDS.toNanos(3)));
        assertNotNull(state.begin(TimeUnit.SECONDS.toNanos(3) + 2));
        assertFalse(state.ready());
    }

    @Test void queuedToggleUsesTheLoadedListAndPreservesClickOrder() {
        PinnedSession state = new PinnedSession();
        state.begin(0);
        assertTrue(state.enqueue(new Edit(Action.TOGGLE, "STONE")));
        assertTrue(state.enqueue(new Edit(Action.TOGGLE, "IRON")));
        assertTrue(state.enqueue(new Edit(Action.TOGGLE, "STONE")));
        assertTrue(state.enqueue(new Edit(Action.ADD, "GOLD")));
        assertTrue(state.enqueue(new Edit(Action.REMOVE, "IRON")));
        List<String> lore = new ArrayList<>(List.of("GOLD", "STONE", "COAL"));
        state.finish(1, true).forEach(edit -> edit.apply(lore));
        assertEquals(List.of("COAL", "STONE", "GOLD"), lore);
        assertFalse(state.enqueue(new Edit(Action.REMOVE, "STONE")));
    }

    @Test void failedRequestsCannotCreateBackpacksOrReplayOldClicks() {
        PinnedSession state = new PinnedSession();
        Object first = state.begin(0);
        assertTrue(state.enqueue(new Edit(Action.TOGGLE, "IRON")));
        assertEquals(1, state.finish(1, false).size());
        assertFalse(state.ready());
        assertFalse(state.accepts(first));
        assertNull(state.begin(2));
        Object second = state.begin(TimeUnit.SECONDS.toNanos(4));
        assertTrue(state.accepts(second));
        assertFalse(state.accepts(first));
        assertTrue(state.finish(TimeUnit.SECONDS.toNanos(5), true).isEmpty());
    }

    @Test void pendingClickCountIsBounded() {
        PinnedSession state = new PinnedSession();
        state.begin(0);
        Edit edit = new Edit(Action.TOGGLE, "IRON");
        for (int i = 0; i < 64; i++) assertTrue(state.enqueue(edit));
        assertFalse(state.enqueue(edit));
        assertEquals(64, state.finish(1, true).size());
    }
}
