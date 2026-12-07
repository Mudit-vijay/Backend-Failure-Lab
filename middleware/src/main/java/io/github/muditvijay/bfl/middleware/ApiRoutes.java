package io.github.muditvijay.bfl.middleware;

/** Route changes have one owner; clients should configure their base URL separately. */
public final class ApiRoutes {
    public static final String JOBS = "/v1/jobs";
    public static final String JOB = JOBS + "/{id}";
    public static final String LABS = "/v1/labs";
    public static final String LAB = LABS + "/{id}";
    private ApiRoutes() { }
}
