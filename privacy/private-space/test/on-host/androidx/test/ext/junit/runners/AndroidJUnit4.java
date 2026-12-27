package androidx.test.ext.junit.runners;

/** Stands in for the runner of the device. */
public class AndroidJUnit4 extends org.robolectric.RobolectricTestRunner {
    public AndroidJUnit4(Class<?> test) throws org.junit.runners.model.InitializationError {
        super(test);
    }
}
