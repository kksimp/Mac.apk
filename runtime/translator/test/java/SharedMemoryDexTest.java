package dalvik.system;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Compile against android-framework.jar; run with java.lang opened for PlainDefiner. */
public final class SharedMemoryDexTest {
    public static void main(String[] args) throws Exception {
        var errors = new ArrayList<java.io.IOException>();
        DexPathList.Element[] elements = DexPathList.makeInMemoryDexElements(new ByteBuffer[] {
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))),
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[1])))
        }, errors);
        if (elements.length != 2 || !errors.isEmpty()) throw new AssertionError(errors);
        if (!Collections.list(elements[0].dexFile.entries()).equals(List.of("fixture/Caller")))
            throw new AssertionError("caller element lost its own class-name identity");
        if (!Collections.list(elements[1].dexFile.entries()).equals(List.of("fixture/Provider")))
            throw new AssertionError("provider element lost its own class-name identity");
        ClassLoader definingLoader = new ClassLoader(SharedMemoryDexTest.class.getClassLoader()) {};
        Class<?> provider = elements[1].dexFile.loadClass("fixture.Provider", definingLoader);
        if (provider == null || !provider.isInterface()) throw new AssertionError("provider is not an interface");
        elements[1].dexFile.close();
        elements[1].dexFile.close(); // Closing one member twice must not retire its sibling's jar.
        Class<?> caller = elements[0].dexFile.loadClass("fixture.Caller", definingLoader);
        if (caller == null || !caller.getMethod("value").invoke(null).equals(42))
            throw new AssertionError("cross-DEX static interface invocation did not return 42");
        elements[0].dexFile.close();

        // Closing the first (group-owner) element first must leave sibling elements usable.
        DexPathList.Element[] ownerFirst = DexPathList.makeInMemoryDexElements(new ByteBuffer[] {
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))),
            null,
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[1])))
        }, null);
        if (ownerFirst.length != 2) throw new AssertionError("null buffer entry should be skipped");
        ownerFirst[0].dexFile.close();
        ownerFirst[0].dexFile.close();
        ClassLoader secondLoader = new ClassLoader(SharedMemoryDexTest.class.getClassLoader()) {};
        Class<?> provider2 = ownerFirst[1].dexFile.loadClass("fixture.Provider", secondLoader);
        if (provider2 == null || !provider2.isInterface())
            throw new AssertionError("closing group owner broke sibling load");
        ownerFirst[1].dexFile.close();

        // BaseDexClassLoader.findClass must resolve elements injected into pathList.dexElements.
        BaseDexClassLoader baseLoader = new BaseDexClassLoader(
                "", null, null, SharedMemoryDexTest.class.getClassLoader());
        DexPathList.Element[] injected = DexPathList.makeInMemoryDexElements(new ByteBuffer[] {
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))),
            ByteBuffer.wrap(Files.readAllBytes(Path.of(args[1])))
        }, errors);
        if (injected.length != 2 || !errors.isEmpty()) throw new AssertionError(errors);
        java.lang.reflect.Field pathListField = BaseDexClassLoader.class.getDeclaredField("pathList");
        pathListField.setAccessible(true);
        DexPathList pathList = (DexPathList) pathListField.get(baseLoader);
        pathList.dexElements = injected;
        Class<?> viaBase = baseLoader.loadClass("fixture.Caller");
        if (viaBase == null || viaBase.getClassLoader() != baseLoader
                || !viaBase.getMethod("value").invoke(null).equals(42)) {
            throw new AssertionError("BaseDexClassLoader did not resolve injected in-memory dexElements");
        }
        for (DexPathList.Element e : injected) e.dexFile.close();
        System.out.println("PASS: cross-DEX interface invocation, per-element names, shared lifetime, owner-first close, BaseDexClassLoader pathList");
    }
}
