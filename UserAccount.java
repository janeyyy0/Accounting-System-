public class UserAccount {
    private final String email;
    private final String password;

    public UserAccount(String email, String password) {
        this.email = email.trim().toLowerCase();
        this.password = password;
    }

    public String getEmail() {
        return email;
    }

    public boolean checkPassword(String inputPassword) {
        return inputPassword != null && password.equals(inputPassword);
    }
}