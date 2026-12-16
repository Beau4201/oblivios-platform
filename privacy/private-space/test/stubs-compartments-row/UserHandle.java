package android.os;

public final class UserHandle {
    private final int id;

    public UserHandle(int id) {
        this.id = id;
    }

    public int getIdentifier() {
        return id;
    }
}
