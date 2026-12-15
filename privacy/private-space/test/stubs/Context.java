package android.content;

/** Stub: only the user of the context. */
public class Context {
    private final int mUserId;

    public Context(int userId) {
        mUserId = userId;
    }

    public int getUserId() {
        return mUserId;
    }
}
