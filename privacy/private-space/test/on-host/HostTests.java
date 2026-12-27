import java.util.Arrays;
import java.util.List;
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;
import org.robolectric.RobolectricTestRunner;

/** Runs a test class of the device on the host. Arguments: the class, and the test methods to run or none for all. */
public class HostTests {
    public static void main(String[] args) throws Exception {
        List<String> names = Arrays.asList(args).subList(1, args.length);
        Request all = Request.runner(new RobolectricTestRunner(Class.forName(args[0])));
        Result result = new JUnitCore().run(all.filterWith(new Filter() {
            @Override
            public boolean shouldRun(Description test) {
                return test.isSuite() || names.isEmpty() || names.contains(test.getMethodName());
            }

            @Override
            public String describe() {
                return names.toString();
            }
        }));
        for (Failure failure : result.getFailures()) {
            String message = String.valueOf(failure.getException()).strip().replaceAll("\\s+", " ");
            System.out.println("FAILED " + failure.getDescription().getMethodName() + ": "
                    + message.substring(0, Math.min(300, message.length())));
            failure.getException().printStackTrace();
        }
        System.out.println(args[0].replaceAll(".*[.]", "") + ": "
                + (result.getRunCount() - result.getFailureCount()) + " of " + result.getRunCount() + " passed");
        System.exit(result.wasSuccessful() && result.getRunCount() > 0 ? 0 : 1);
    }
}
