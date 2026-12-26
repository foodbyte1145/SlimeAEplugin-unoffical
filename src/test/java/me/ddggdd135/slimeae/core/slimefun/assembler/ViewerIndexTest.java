package me.ddggdd135.slimeae.core.slimefun.assembler;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ViewerIndexTest {
    private final ViewerIndex<String, Object> views = new ViewerIndex<>();

    @Test
    void lastViewerClosesAndStaleCloseDoesNotRemoveReplacement() {
        Object first = new String("menu"), second = new String("menu");
        views.open("here", first);
        views.close(first, true);
        assertTrue(views.isActive("here", first));
        views.open("here", second);
        views.close(first, false);
        assertTrue(views.isActive("here", second));
        views.close(second, false);
        assertTrue(views.isEmpty());
        assertFalse(views.needsLookup("here", true));
    }

    @Test
    void movedInventoryCanBeFoundOnlyOnRecheckAndUnloadIsSelective() {
        Object menu = new Object();
        views.open("old", menu);
        views.recheck(value -> true, (loc, value) -> false);
        assertFalse(views.needsLookup("old", false));
        assertFalse(views.needsLookup("new", false));
        assertTrue(views.needsLookup("new", true));
        views.open("new", menu);
        assertFalse(views.needsLookup("old", true));
        views.open("other", new Object());
        views.unload("other"::equals, value -> value == menu);
        assertTrue(views.isActive("new", menu));
        views.remove("new");
        assertTrue(views.isEmpty());
        views.open("remote", menu);
        views.unload("remote"::equals, value -> true);
        assertFalse(views.isActive("remote", menu));
        assertTrue(views.needsLookup("remote", true));
        views.open("remote", menu);
        assertFalse(views.needsLookup("unrelated", true));
        views.close(menu, false);
        assertTrue(views.isEmpty());
        views.locate(menu);
        views.recheck(value -> false, (loc, value) -> fail());
        assertTrue(views.isEmpty());
    }
}
