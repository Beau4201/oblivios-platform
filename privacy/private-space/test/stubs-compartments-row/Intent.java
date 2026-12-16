package android.content;

import java.util.HashMap;
import java.util.Map;

public class Intent {
    public String pkg;
    public String cls;
    public final Map<String, Object> extras = new HashMap<>();

    public Intent setClassName(String packageName, String className) {
        pkg = packageName;
        cls = className;
        return this;
    }

    public Intent putExtra(String key, int value) {
        extras.put(key, value);
        return this;
    }
}
