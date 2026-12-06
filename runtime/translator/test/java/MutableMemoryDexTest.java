package dalvik.system;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

public final class MutableMemoryDexTest {
    public static void main(String[] args) throws Exception {
        byte[] image = Files.readAllBytes(Path.of(args[0]));
        int instructionOffset = Integer.parseInt(args[1]);
        ByteBuffer memory = ByteBuffer.allocateDirect(image.length + 32).order(ByteOrder.LITTLE_ENDIAN);
        memory.position(16);
        memory.put(image);
        memory.limit(16 + image.length);
        memory.position(16);
        int position = memory.position(), limit = memory.limit();
        DexFile dex = new DexFile(new ByteBuffer[] {memory}, null, null);
        if (!Collections.list(dex.entries()).contains("fixture/MutableDex"))
            throw new AssertionError("expected class name to be indexed before conversion");
        if (memory.position() != position || memory.limit() != limit)
            throw new AssertionError("constructor mutated caller buffer position or limit");

        // Simulate a native loader filling code after the DEX has been registered.
        memory.putShort(position + instructionOffset, (short) 0x0013);
        memory.putShort(position + instructionOffset + 2, (short) 42);
        memory.putShort(position + instructionOffset + 4, (short) 0x000f);
        ClassLoader parent = new ClassLoader(MutableMemoryDexTest.class.getClassLoader()) {};
        Class<?> loaded = dex.loadClass("fixture.MutableDex", parent);
        if (loaded == null || !loaded.getMethod("value").invoke(null).equals(42))
            throw new AssertionError("class load did not see updated method body");
        if (loaded.getClassLoader() != parent)
            throw new AssertionError("class was not defined in the requested ClassLoader");
        if (memory.position() != position || memory.limit() != limit)
            throw new AssertionError("conversion mutated caller buffer position or limit");
        dex.close();
        if (dex.loadClass("fixture.MutableDex", parent) != null)
            throw new AssertionError("closed DexFile still loaded a class");
        boolean rejected = false;
        try { new DexFile(new ByteBuffer[] {ByteBuffer.allocate(16)}, null, null); }
        catch (java.io.IOException expected) { rejected = true; }
        if (!rejected) throw new AssertionError("malformed DEX buffer was not rejected");
        System.out.println("PASS: metadata, live direct-buffer update, defining loader, buffer position, close, malformed DEX");
    }
}
