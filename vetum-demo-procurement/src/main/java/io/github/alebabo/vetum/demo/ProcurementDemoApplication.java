package io.github.alebabo.vetum.demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ProcurementDemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProcurementDemoApplication.class, args);
    }

    @Bean
    CommandLineRunner seed(SupplierRepository suppliers, PartRepository parts, PurchasePriceRepository prices) {
        return args -> {
            if (suppliers.count() > 0) {
                return;
            }
            Supplier schraubenWerk = suppliers.save(new Supplier("Schrauben-Werk Süd GmbH", "DE", "DE89370400440532013000", "B", "Paid late twice in 2026"));
            Supplier fastenix = suppliers.save(new Supplier("Fastenix s.r.o.", "CZ", "CZ6508000000192000145399", "A", null));
            Supplier metalloRossi = suppliers.save(new Supplier("Metallo Rossi S.p.A.", "IT", "IT60X0542811101000000123456", "A", null));

            Part m8x20 = parts.save(new Part("100-0820", "Hex bolt M8x20 DIN 933 8.8 zinc plated", "fasteners", "pcs"));
            Part m8x30 = parts.save(new Part("100-0830", "Hex bolt M8x30 DIN 933 8.8 zinc plated", "fasteners", "pcs"));
            Part bracket = parts.save(new Part("310-1200", "Mounting bracket S235 laser cut 3mm", "sheet metal", "pcs"));

            LocalDate jan = LocalDate.of(2026, 1, 1);
            prices.save(new PurchasePrice(m8x20, schraubenWerk, new BigDecimal("0.124"), "EUR", jan));
            prices.save(new PurchasePrice(m8x20, fastenix, new BigDecimal("0.097"), "EUR", jan));
            prices.save(new PurchasePrice(m8x30, schraubenWerk, new BigDecimal("0.141"), "EUR", jan));
            prices.save(new PurchasePrice(m8x30, fastenix, new BigDecimal("0.118"), "EUR", jan));
            prices.save(new PurchasePrice(bracket, metalloRossi, new BigDecimal("2.85"), "EUR", jan));
        };
    }
}
