package io.github.alebabo.vetum.spring.testapp;

import io.github.alebabo.vetum.core.AgentAction;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PriceService {

    private final EntityManager entityManager;

    public PriceService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @AgentAction(description = "Raises a purchase price by an amount", undo = "lowerPrice")
    public void raisePrice(long priceId, BigDecimal by) {
        PurchasePrice price = load(priceId);
        price.price = price.price.add(by);
    }

    public void lowerPrice(long priceId, BigDecimal by) {
        PurchasePrice price = load(priceId);
        BigDecimal lowered = price.price.subtract(by);
        if (lowered.signum() <= 0) {
            throw new IllegalStateException("Price must stay positive, would be " + lowered);
        }
        price.price = lowered;
    }

    @AgentAction(description = "Changes the part number of a price")
    public void renamePart(long priceId, String partNumber) {
        load(priceId).partNumber = partNumber;
    }

    private PurchasePrice load(long priceId) {
        PurchasePrice price = entityManager.find(PurchasePrice.class, priceId);
        if (price == null) {
            throw new IllegalArgumentException("Price " + priceId + " does not exist");
        }
        return price;
    }
}
