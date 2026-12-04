public class UserAccount {
    private final String email;
    private final String password;

    public UserAccount(String email, String password) {
        this.email = email.trim().toLowerCase(java.util.Locale.ROOT);
        this.password = password;
    }

    public String getEmail() {
        return email;
    }

    public boolean checkPassword(String inputPassword) {
        return Passwords.matches(inputPassword, password);
    }

    public String getPasswordForDatabase() {
        return password;
    }
}
