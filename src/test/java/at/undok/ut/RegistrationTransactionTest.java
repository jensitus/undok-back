package at.undok.ut;

import at.undok.auth.manager.UndokAuthenticationManager;
import at.undok.auth.model.dto.SignUpDto;
import at.undok.auth.model.dto.UserDto;
import at.undok.auth.model.entity.User;
import at.undok.auth.repository.RoleRepo;
import at.undok.auth.repository.TwoFactorRepo;
import at.undok.auth.repository.UserRepo;
import at.undok.auth.security.JwtProvider;
import at.undok.auth.service.AuthService;
import at.undok.auth.service.UserService;
import at.undok.auth.serviceimpl.AuthServiceImpl;
import at.undok.auth.serviceimpl.RoleService;
import at.undok.common.encryption.AttributeEncryptor;
import at.undok.common.mailer.impl.UndokMailer;
import at.undok.common.message.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.modelmapper.ModelMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.MailSendException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression test for #16: a sign-up must not leave an account behind when the
 * confirmation e-mail cannot be sent.
 *
 * <p>The test runs a minimal Spring context with a real JDBC transaction
 * manager and an in-memory H2 database. The user repository is a Mockito mock
 * whose save operation inserts through the same JdbcTemplate, so the database
 * sees exactly what the real JPA repository would do inside the service
 * transaction.</p>
 */
@SpringJUnitConfig(classes = RegistrationTransactionTest.TestConfig.class)
class RegistrationTransactionTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepo userRepo;

    @Autowired
    private UndokMailer mailer;

    @Autowired
    private ModelMapper modelMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS users");
        jdbcTemplate.execute("CREATE TABLE users ("
                + "id UUID PRIMARY KEY, "
                + "username VARCHAR(255), "
                + "email VARCHAR(255), "
                + "password VARCHAR(255), "
                + "confirmed BOOLEAN, "
                + "confirmation_token VARCHAR(255), "
                + "confirmation_token_created_at TIMESTAMP, "
                + "created_at TIMESTAMP)");

        reset(userRepo, mailer, modelMapper, passwordEncoder);

        when(passwordEncoder.encode(anyString())).thenReturn("encoded-password");
        when(modelMapper.map(any(User.class), eq(UserDto.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            UserDto dto = new UserDto();
            dto.setId(user.getId());
            dto.setUsername(user.getUsername());
            dto.setEmail(user.getEmail());
            dto.setConfirmed(user.getConfirmed());
            return dto;
        });
        when(userRepo.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            UUID id = UUID.randomUUID();
            user.setId(id);
            jdbcTemplate.update("INSERT INTO users "
                            + "(id, username, email, password, confirmed, confirmation_token, "
                            + "confirmation_token_created_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    id, user.getUsername(), user.getEmail(), user.getPassword(), user.getConfirmed(),
                    user.getConfirmationToken(), user.getConfirmationTokenCreatedAt(), user.getCreatedAt());
            return user;
        });
    }

    @Test
    void mailFailureRollsBackUserCreation() {
        doThrow(new MailSendException("SMTP unavailable"))
                .when(mailer).createConfirmationMail(any(User.class), anyString());

        assertThatThrownBy(() -> authService.createUserAfterSignUp(signUp("newuser", "New.User@Example.org")))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("SMTP unavailable");

        verify(userRepo).save(any(User.class));
        verify(mailer).createConfirmationMail(any(User.class), anyString());
        assertThat(countUsers()).isZero();
    }

    @Test
    void successfulMailCommitsUnconfirmedUser() {
        when(mailer.createConfirmationMail(any(User.class), anyString()))
                .thenReturn(new Message("We've sent you a message confirming your", true));

        UserDto created = authService.createUserAfterSignUp(signUp("newuser", "New.User@Example.org"));

        assertThat(created.getUsername()).isEqualTo("newuser");
        assertThat(created.getEmail()).isEqualTo("new.user@example.org");
        assertThat(created.getConfirmed()).isFalse();
        assertThat(countUsers()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT email FROM users", String.class))
                .isEqualTo("new.user@example.org");
        assertThat(jdbcTemplate.queryForObject("SELECT password FROM users", String.class))
                .isEqualTo("encoded-password");
        assertThat(jdbcTemplate.queryForObject("SELECT confirmation_token FROM users", String.class))
                .isNotBlank();
    }

    private int countUsers() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        return count == null ? 0 : count;
    }

    private SignUpDto signUp(String username, String email) {
        SignUpDto dto = new SignUpDto();
        dto.setUsername(username);
        dto.setEmail(email);
        dto.setPassword("secret123");
        dto.setPasswordConfirmation("secret123");
        return dto;
    }

    @Configuration
    @EnableTransactionManagement
    static class TestConfig {

        @Bean
        static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
            PropertySourcesPlaceholderConfigurer configurer = new PropertySourcesPlaceholderConfigurer();
            Properties properties = new Properties();
            properties.setProperty("service.b.org.app.jwtExpiration", "36000000");
            properties.setProperty("at.undok.secondFactorJwtExpiration", "300000");
            properties.setProperty("service.b.org.app.baseUrl", "http://localhost/service");
            properties.setProperty("at.undok.app.undokFromSender", "noreply@example.org");
            configurer.setProperties(properties);
            return configurer;
        }

        @Bean
        DataSource dataSource() {
            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("org.h2.Driver");
            dataSource.setUrl("jdbc:h2:mem:registration-tx;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE");
            dataSource.setUsername("sa");
            dataSource.setPassword("");
            return dataSource;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        UserRepo userRepo() {
            return mock(UserRepo.class);
        }

        @Bean
        UndokMailer mailer() {
            return mock(UndokMailer.class);
        }

        @Bean
        ModelMapper modelMapper() {
            return mock(ModelMapper.class);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            return mock(PasswordEncoder.class);
        }

        @Bean
        AuthService authService(UserRepo userRepo, ModelMapper modelMapper, PasswordEncoder passwordEncoder,
                                UndokMailer mailer) {
            // Only the collaborators used by createUserAfterSignUp need real behaviour here.
            return new AuthServiceImpl(
                    mock(AuthenticationManager.class),
                    mock(JwtProvider.class),
                    userRepo,
                    modelMapper,
                    passwordEncoder,
                    mock(RoleRepo.class),
                    mock(UserService.class),
                    mailer,
                    mock(RoleService.class),
                    mock(AttributeEncryptor.class),
                    mock(TwoFactorRepo.class),
                    mock(UndokAuthenticationManager.class));
        }
    }
}
