package de.feuerwehr.manager.user;

import de.feuerwehr.manager.technik.Vehicle;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    /** Optional: Anmeldung zusätzlich mit dieser E-Mail (z. B. von Personen-Stammdaten). */
    @Column(name = "login_email", unique = true, length = 255)
    private String loginEmail;

    /** Persönlicher Divera-Zugangsschlüssel (spätere Benutzer-Funktionen). */
    @Column(name = "divera_api_key", length = 512)
    private String diveraApiKey;

    @Column(name = "totp_secret", length = 512)
    private String totpSecret;

    @Column(name = "totp_enabled", nullable = false)
    private boolean totpEnabled;

    /** UI-Farbschema: {@code light} oder {@code dark}. */
    @Column(nullable = false, length = 8)
    private String theme = "dark";

    /** Persönliches Startseiten-Layout (JSON-Array von Widget-IDs). */
    @Column(name = "dashboard_layout_json", columnDefinition = "TEXT")
    private String dashboardLayoutJson;

    /** BCrypt-Hash; null möglich für reine RFID-Nutzer (später). */
    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Column(name = "first_name", length = 100)
    private String firstName;

    @Column(name = "last_name", length = 100)
    private String lastName;

    private LocalDate birthdate;

    /** true = Selbstregistrierung, Freischaltung durch Admin ausstehend. */
    @Column(name = "registration_pending", nullable = false)
    private boolean registrationPending;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private UserRole role = UserRole.USER;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id")
    private Unit unit;

    /** Dienstgrad / Funktion / Standardrolle mit Modul-Berechtigungen. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organizational_role_id")
    private UnitRole organizationalRole;

    /** true = Tablet-/Fahrzeugkonto, kein Personenkonto. */
    @Column(name = "vehicle_account", nullable = false)
    private boolean vehicleAccount;

    /** true = Test-Tablet ohne echtes Fahrzeug. */
    @Column(name = "test_account", nullable = false)
    private boolean testAccount;

    /** Zugeordnetes Fahrzeug; nur bei Fahrzeugkonten gesetzt. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;

    /** Wiederherstellbares Fahrzeugpasswort (AES-GCM), nur bei Fahrzeugkonten. */
    @Column(name = "vehicle_password_enc", length = 512)
    private String vehiclePasswordEnc;

    @Column(nullable = false)
    private boolean active = true;

    /** true = nach Login muss das Passwort geändert werden (z. B. zugesandtes Initialpasswort). */
    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "privacy_notice_version", length = 32)
    private String privacyNoticeVersion;

    @Column(name = "privacy_notice_accepted_at")
    private Instant privacyNoticeAcceptedAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "anonymized_at")
    private Instant anonymizedAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "user")
    private List<UserRfidCard> rfidCards = new ArrayList<>();
}
