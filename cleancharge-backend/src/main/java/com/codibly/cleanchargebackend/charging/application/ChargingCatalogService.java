package com.codibly.cleanchargebackend.charging.application;

import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerEntity;
import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.regex.Pattern;

@Service
public class ChargingCatalogService {

    private static final Pattern CHARGER_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,79}");

    private final ChargerRepository chargerRepository;

    public ChargingCatalogService(ChargerRepository chargerRepository) {
        this.chargerRepository = chargerRepository;
    }

    @Transactional(readOnly = true)
    public List<ChargerEntity> findActiveChargers(Integer regionId) {
        if (regionId != null && (regionId < 1 || regionId > 14)) {
            throw new InvalidChargerQueryException();
        }
        try {
            return regionId == null
                    ? chargerRepository.findAllByActiveTrueOrderById()
                    : chargerRepository.findByActiveTrueAndRegionIdOrderById(regionId.shortValue());
        } catch (RuntimeException failure) {
            throwIfUnavailable(failure);
            throw failure;
        }
    }

    @Transactional(readOnly = true)
    public ChargerEntity findActiveCharger(String id) {
        if (id == null || !CHARGER_ID.matcher(id).matches()) {
            throw new InvalidChargerQueryException();
        }
        try {
            return chargerRepository.findByIdAndActiveTrue(id).orElseThrow(ChargerNotFoundException::new);
        } catch (RuntimeException failure) {
            throwIfUnavailable(failure);
            throw failure;
        }
    }

    private static void throwIfUnavailable(RuntimeException failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TransientDataAccessException
                    || current instanceof TransactionTimedOutException
                    || current instanceof DataAccessException dataAccessException
                    && dataAccessException.getClass().getSimpleName().contains("ResourceFailure")) {
                throw new ChargingUnavailableException(failure);
            }
        }
    }
}
