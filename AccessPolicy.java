/** The designated administrator is assigned by database migration/provisioning, never by a client role field. */
final class AccessPolicy {
    static final String ADMIN_EMAIL = "admin@company.com";
    static boolean reservedAdmin(String email) {
        return email != null && ADMIN_EMAIL.equalsIgnoreCase(email.trim());
    }
    private AccessPolicy() { }
}
