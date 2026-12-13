import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Sinh BCrypt hash cho seed dữ liệu giả.
 *
 * Dùng đúng encoder của production (`BCryptPasswordEncoder` mặc định) để tài
 * khoản seed đăng nhập được sau khi script SQL được chạy.
 *
 * Chạy:
 *   java -cp "<spring-security-crypto.jar>:<spring-core.jar>:<commons-logging.jar>" GenHash.java <password>
 */
public class GenHash {
    public static void main(String[] args) {
        String password = args.length > 0 ? args[0] : "GoPitch@2026";
        String hash = new BCryptPasswordEncoder().encode(password);
        System.out.println(hash);
    }
}
