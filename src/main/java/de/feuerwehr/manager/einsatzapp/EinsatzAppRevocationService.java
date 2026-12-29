package de.feuerwehr.manager.einsatzapp;

import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EinsatzAppRevocationService {

    public static final String REVOKED_MESSAGE = "Dieses Gerät wurde abgemeldet.";

    private final EinsatzappUserRevocationRepository revocationRepository;
    private final EinsatzappDeviceTokenRepository deviceTokenRepository;
    private final UserRepository userRepository;
    private final UnitRepository unitRepository;
    private final FcmPushClient fcmPushClient;

    @Transactional(readOnly = true)
    public boolean isRevoked(long userId) {
        return revocationRepository.existsByUserId(userId);
    }

    @Transactional(readOnly = true)
    public boolean isRevoked(long userId, long unitId) {
        return revocationRepository.existsByUserIdAndUnitId(userId, unitId);
    }

    @Transactional
    public void revoke(long unitId, long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new IllegalArgumentException("Benutzer nicht gefunden."));
        Unit unit = unitRepository.findById(unitId).orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden."));
        List<String> tokens = deviceTokenRepository.findByUserIdAndUnitId(userId, unitId).stream()
                .map(EinsatzappDeviceToken::getFcmToken)
                .filter(token -> token != null && !token.isBlank())
                .toList();
        if (!tokens.isEmpty()) {
            fcmPushClient.sendAlarmNotification(tokens, "Abgemeldet", REVOKED_MESSAGE, 0L, "force_logout");
        }
        deviceTokenRepository.deleteByUserIdAndUnitId(userId, unitId);
        if (!revocationRepository.existsByUserIdAndUnitId(userId, unitId)) {
            EinsatzappUserRevocation row = new EinsatzappUserRevocation();
            row.setUserId(user.getId());
            row.setUnitId(unit.getId());
            row.setRevokedAt(Instant.now());
            revocationRepository.save(row);
        }
    }

    @Transactional
    public void allowAgain(long unitId, long userId) {
        if (!userRepository.existsById(userId)) {
            throw new IllegalArgumentException("Benutzer nicht gefunden.");
        }
        revocationRepository.deleteByUserIdAndUnitId(userId, unitId);
    }
}
