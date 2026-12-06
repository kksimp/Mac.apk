// dalvik.system.DexPathList -- ART's internal list of dex/native-lib elements
// that backs a BaseDexClassLoader (the `pathList` field). It is package-private
// in AOSP, but a number of plugin/hotfix frameworks (Tinker, RePlugin, etc.)
// reach it BY REFLECTION: they read BaseDexClassLoader.pathList, then mutate its
// `dexElements` / `nativeLibraryDirectories` arrays to inject patched code. A
// missing class makes those `Class.forName("dalvik.system.DexPathList")` /
// field-type lookups fail.
//
// AOSP shape we mirror (the fields the reflection-based hotfix tools name):
//   Element[] dexElements
//   List<File> nativeLibraryDirectories
//   plus String findLibrary(String) / getDexPaths() helpers.
//
// BaseDexClassLoader.findClass consults this list before its URL-backed file
// entries (and AppClassLoader falls back to BaseDexClassLoader.findClass for
// classes absent from classes.jar). Replacing dexElements therefore makes
// dynamically registered elements visible, including ByteBuffer-backed elements
// built by native loaders. One in-memory group shares its conversion/type
// universe while retaining per-element DexFile identities.
package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public final class DexPathList {

    /** AOSP field name and element-array type. Reflective and JNI loaders
     *  replace this array to make newly registered DEX definitions visible. */
    volatile Element[] dexElements = new Element[0];
    private ClassLoader definingContext;

    /** AOSP field name (list of dirs searched for native libs). */
    List<File> nativeLibraryDirectories = new ArrayList<>();

    /** AOSP-internal Element type (package-private, matching AOSP). Reflection
     *  and JNI callers sometimes read or construct these; keep package-private
     *  visibility so FRAMEWORK_ID class-shape hashes stay unchanged. */
    static final class Element {
        final File path;
        final DexFile dexFile;
        Element(File path) { this.path = path; this.dexFile = null; }
        Element(DexFile dexFile) { this.path = null; this.dexFile = dexFile; }
        @Override public String toString() {
            return "dex file \"" + (dexFile != null ? dexFile : path) + "\"";
        }
    }

    DexPathList() {}

    DexPathList(ClassLoader definingContext, String dexPath,
                String librarySearchPath, File optimizedDirectory) {
        this.definingContext = definingContext;
        if (librarySearchPath != null && !librarySearchPath.isEmpty()) {
            for (String p : librarySearchPath.split(File.pathSeparator)) {
                if (!p.isEmpty()) nativeLibraryDirectories.add(new File(p));
            }
        }
        if (dexPath != null && !dexPath.isEmpty()) {
            List<Element> els = new ArrayList<>();
            for (String p : dexPath.split(File.pathSeparator)) {
                if (!p.isEmpty()) els.add(new Element(new File(p)));
            }
            dexElements = els.toArray(new Element[0]);
        }
    }

    /** AOSP DexPathList.addDexPath: append one element. */
    synchronized void addDexPath(String p) {
        Element[] n = java.util.Arrays.copyOf(dexElements, dexElements.length + 1);
        n[dexElements.length] = new Element(new File(p));
        dexElements = n;
    }

    /** Android 14's retained hidden API, also reached through JNI by dynamic
     *  loaders: preserve buffer positions, skip null/invalid images and report
     *  IOExceptions to {@code suppressed} when non-null. Elements participate
     *  in loading once callers install them into {@code dexElements}. */
    public static Element[] makeInMemoryDexElements(ByteBuffer[] buffers,
                                                    List<IOException> suppressed) {
        if (buffers == null || buffers.length == 0) return new Element[0];
        List<Element> elements = new ArrayList<>();
        for (ByteBuffer buffer : buffers) {
            if (buffer == null) continue;
            try {
                elements.add(new Element(new DexFile(new ByteBuffer[] { buffer }, null, null)));
            } catch (IOException failure) {
                if (suppressed != null) suppressed.add(failure);
            }
        }
        List<DexFile> files = new ArrayList<>(elements.size());
        for (Element element : elements) files.add(element.dexFile);
        DexFile.shareMemoryConversion(files);
        return elements.toArray(new Element[0]);
    }

    public Class<?> findClass(String name, List<Throwable> suppressed) {
        Element[] elements = dexElements;
        if (elements == null) return null;
        for (Element element : elements) {
            if (element == null || element.dexFile == null) continue;
            Class<?> found = element.dexFile.loadClassBinaryName(name, definingContext, suppressed);
            if (found != null) return found;
        }
        return null;
    }

    /** AOSP: search the native-library directories for a lib. Mac.apk resolves
     *  native libs in AppClassLoader.findLibrary, not here, so this returns null
     *  (callers fall back to the loader's findLibrary). */
    public String findLibrary(String libraryName) {
        return null;
    }

    /** AOSP: the configured dex code paths, joined. */
    public String getDexPaths() {
        StringBuilder sb = new StringBuilder();
        Element[] elements = dexElements;
        if (elements != null) {
            for (Element e : elements) {
                if (sb.length() > 0) sb.append(File.pathSeparator);
                sb.append(e);
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "DexPathList[" + getDexPaths() + ",nativeLibraryDirectories="
                + nativeLibraryDirectories + "]";
    }
}
