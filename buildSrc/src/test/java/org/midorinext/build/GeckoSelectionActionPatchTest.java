package org.midorinext.build;

import static org.junit.Assert.*;

import android.view.MenuItem;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import org.junit.Test;
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

public class GeckoSelectionActionPatchTest {
    @Test
    public void upstreamCrashesOnAnUnavailableAction() throws Exception {
        Object delegate = delegate(false);
        delegate.getClass().getField("selection").set(delegate, new Selection());
        InvocationTargetException error = assertThrows(InvocationTargetException.class,
                () -> perform(delegate, "copy"));
        assertTrue(error.getCause() instanceof IllegalStateException);
    }

    @Test
    public void staleClickDoesNotExecuteOrClearTheReplacementSelection() throws Exception {
        Object delegate = delegate(true);
        Selection selection = new Selection();
        delegate.getClass().getField("selection").set(delegate, selection);
        assertFalse(perform(delegate, "copy"));
        assertEquals(0, selection.executions);
        assertEquals(0, delegate.getClass().getField("clears").getInt(delegate));
        selection.available = true;
        assertTrue(perform(delegate, "copy"));
        assertEquals(1, selection.executions);
        assertEquals(1, delegate.getClass().getField("clears").getInt(delegate));
    }

    @Test
    public void externalActionsAndMissingSelectionsKeepTheirBehavior() throws Exception {
        Object delegate = delegate(true);
        assertFalse(perform(delegate, "paste"));
        assertTrue(perform(delegate, "android.intent.action.PROCESS_TEXT"));
        assertEquals(1, delegate.getClass().getField("externalActions").getInt(delegate));
    }

    @Test
    public void missingExecutionRequiresReview() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, GeckoSelectionActionPatch.DELEGATE,
                null, "java/lang/Object", null);
        writer.visitEnd();
        assertThrows(IllegalStateException.class, () -> GeckoSelectionActionPatch.apply(writer.toByteArray()));
    }

    private static boolean perform(Object delegate, String action) throws Exception {
        return (boolean) delegate.getClass().getMethod("performAction", String.class, MenuItem.class)
                .invoke(delegate, action, null);
    }

    private static Object delegate(boolean patched) throws Exception {
        byte[] bytes;
        try (InputStream input = GeckoSelectionActionPatchTest.class.getResourceAsStream(
                "/" + GeckoSelectionActionPatch.DELEGATE + ".class")) {
            bytes = input.readAllBytes();
        }
        byte[] transformed = patched ? GeckoSelectionActionPatch.apply(bytes) : bytes;
        Class<?> type = new ClassLoader(GeckoSelectionActionPatchTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(GeckoSelectionActionPatch.DELEGATE.replace('/', '.'),
                        transformed, 0, transformed.length);
            }
        }.define();
        return type.getConstructor().newInstance();
    }
}
