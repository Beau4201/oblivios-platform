package android.content.pm;

/** Stub: the three fields of UserInfo that UserJourneyLogger reads. */
public class UserInfo {
    public int id;
    public String userType;
    public int flags;

    public UserInfo(int id, String userType, int flags) {
        this.id = id;
        this.userType = userType;
        this.flags = flags;
    }
}
