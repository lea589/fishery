import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class DemoHash {
    public static void main(String[] args) {
        System.out.println(new BCryptPasswordEncoder().encode(System.getenv("FISH_ACCEPT_PASSWORD")));
    }
}
