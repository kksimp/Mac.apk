import android.content.Context;
import android.util.AttributeSet;
import android.widget.Button;

/**
 * Button's two-argument constructor asks for the theme's buttonStyle, for a subclass too; a
 * subclass that passes its own defStyleAttr does not. From the repository root, after
 * runtime/scripts/build.sh:
 * CP=runtime/build/lib/macapk-loader.jar:runtime/build/lib/android-framework.jar
 * javac -cp $CP -d /tmp/button-style debug/ButtonStyleSubclassTest.java
 * java -Djava.awt.headless=true -cp /tmp/button-style:$CP ButtonStyleSubclassTest
 */
public final class ButtonStyleSubclassTest {
    static final class Inheriting extends Button {
        Inheriting(Context context, AttributeSet attributes) { super(context, attributes); }
    }

    static final class OptingOut extends Button {
        OptingOut(Context context, AttributeSet attributes) { super(context, attributes, 0); }
    }

    public static void main(String[] args) {
        boolean inheriting = new Inheriting(null, null).macapkUsesButtonStyle();
        boolean optingOut = new OptingOut(null, null).macapkUsesButtonStyle();
        System.out.println("inheriting: " + inheriting + ", opting out: " + optingOut);
        if (!inheriting || optingOut) System.exit(1);
        System.out.println("PASS");
    }
}
