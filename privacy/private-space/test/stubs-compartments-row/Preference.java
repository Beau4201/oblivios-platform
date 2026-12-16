package androidx.preference;

public class Preference {
    private final String key;

    public Preference(String key) {
        this.key = key;
    }

    public String getKey() {
        return key;
    }
}
