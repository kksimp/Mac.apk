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
// The FIELD SHAPES MATTER. Native crash reporters call GetFieldID with AOSP
// descriptors such as "[Ldalvik/system/DexPathList$Element;" and
// "Ldalvik/system/DexFile;". A mismatched descriptor returns NULL, and a caller
// that skips the NULL check passes garbage to GetArrayLength / GetObjectField
// and faults. Keep the AOSP types (and usable values) even though no Mac.apk
// class loading goes through this list.
//
// Mac.apk does not route real class loading through this object (BaseDexClassLoader
// is a URLClassLoader, so the live element list lives in URLClassLoader's
// internal ucp). This class therefore exists primarily so the TYPE resolves and
// the named fields are present for reflective probes; mutating its arrays does
// NOT redirect Mac.apk's loading (the hotfix would not take effect, but the
// reflective access succeeds instead of crashing the app at startup).
package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

public final class DexPathList {

    /** AOSP field name and component type. Reflective hotfix tools and native
     *  crash reporters index/replace this array. We start it empty (our real
     *  loading is URLClassLoader-backed). */
    Element[] dexElements = new Element[0];

    /** AOSP field name (list of dirs searched for native libs). */
    List<File> nativeLibraryDirectories = new ArrayList<>();

    /** AOSP-internal Element type. Native crash reporters read Element.dexFile
     *  (and sometimes zip/dir) by JNI with the AOSP field descriptors, so the
     *  whole field set must exist AND hold usable values -- a missing field
     *  makes GetFieldID return NULL, and a null value makes a caller that skips
     *  its NULL check fault just the same. */
    static final class Element {
        final File path;
        final File dir;
        final boolean isDirectory;
        final File zip;
        final DexFile dexFile;
        final String zipPath;
        ZipFile zipFile;
        boolean initialized;

        Element(File path) {
            this.path = path;
            this.isDirectory = path.isDirectory();
            this.dir = isDirectory ? path : null;
            this.zip = isDirectory ? null : path;
            this.zipPath = null;
            DexFile df = null;
            if (!isDirectory) {
                try {
                    df = new DexFile(path);
                } catch (IOException ignored) {
                    // A non-dex path is still a valid AOSP element (a directory
                    // or a zip without dex); leave dexFile null in that case.
                }
            }
            this.dexFile = df;
        }
        @Override public String toString() {
            return "dex file \"" + path + "\"";
        }
    }

    DexPathList() {}

    DexPathList(ClassLoader definingContext, String dexPath,
                String librarySearchPath, File optimizedDirectory) {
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

    /** AOSP: search the native-library directories for a lib. Mac.apk resolves
     *  native libs in AppClassLoader.findLibrary, not here, so this returns null
     *  (callers fall back to the loader's findLibrary). */
    public String findLibrary(String libraryName) {
        return null;
    }

    /** AOSP: the configured dex code paths, joined. */
    public String getDexPaths() {
        StringBuilder sb = new StringBuilder();
        for (Element e : dexElements) {
            if (sb.length() > 0) sb.append(File.pathSeparator);
            sb.append(e);
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "DexPathList[" + getDexPaths() + ",nativeLibraryDirectories="
                + nativeLibraryDirectories + "]";
    }
}
