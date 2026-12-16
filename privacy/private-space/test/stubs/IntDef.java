package android.annotation;

/** Stub: the annotation the constants of UserJourneyLogger are declared with. */
public @interface IntDef {
    String[] prefix() default {};

    int[] value() default {};

    boolean flag() default false;
}
