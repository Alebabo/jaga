# Getting started

This guide takes a Spring Boot app with Spring Data JPA and makes part of it available to AI agents
through MCP, with every write going through review.

Requirements: Java 21, Spring Boot 4.2, Spring AI 2.1, Hibernate 7 (comes with Boot).

## 1. Add the dependencies

JAGA is on Maven Central:

```kotlin
// build.gradle.kts
dependencies {
    implementation("io.github.alebabo:jaga-spring-boot-starter:0.1.0")
    implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
}
```

The starter configures itself when an `EntityManagerFactory` exists. Set `jaga.enabled=false` to switch
it off.

## 2. Expose a repository for reads

```java
@AgentExposed(description = "a supplier we buy from", masked = "iban", hidden = "internalNote")
public interface SupplierRepository extends JpaRepository<Supplier, Long> {}
```

Agents now get `supplier_get` and `supplier_list`. `iban` comes back as `"***"`, `internalNote`
doesn't appear at all, and every list call is capped (`maxResults`, default 50) and paginated.

## 3. Let agents propose row changes (optional)

```java
@AgentExposed(description = "negotiated unit price of a part at a supplier",
              writes = true, readOnly = "currency")
public interface PurchasePriceRepository extends JpaRepository<PurchasePrice, Long> {}
```

This adds `purchase_price_propose_update`, `_propose_create` and `_propose_delete`. They never write:
they return a changeset with a diff that a human approves.

Row tools bypass your service layer. If the data has business rules, use actions instead.

## 4. Expose service methods as actions

```java
@Service
public class BankService {

    @AgentAction(description = "Transfers money between two accounts", undo = "reverseTransfer")
    @Transactional
    public void transfer(long fromAccount, long toAccount, BigDecimal amount) {
        // your normal validation and locking
    }

    @Transactional
    public void reverseTransfer(long fromAccount, long toAccount, BigDecimal amount) {
        transfer(toAccount, fromAccount, amount);
    }
}
```

- The tool is called `transfer`, its input schema is generated from the parameters. JAGA adds a
  required `reason` and an optional `requestId`.
- Compile with `-parameters` so parameter names are available.
- The `undo` method must be on the same bean and take the same parameters.

## 5. Mark fields that matter

```java
@Entity
public class Account {
    @Id Long id;
    @Critical("money") BigDecimal balance;
    @Critical("payout destination") @AccessLogged("PII") String iban;
    String label;
}
```

- `@Critical`: actions that change this field wait for a human (with the default
  `approval = IF_CRITICAL`), and every change is written to the critical change log.
- `@AccessLogged`: every time the field is handed to an agent, a line goes to the access log.

## 6. Protect the review API

The review API and UI live under `/jaga`. Whoever can call `POST /jaga/changesets/{id}/approve` can
approve agent writes, so put it behind Spring Security:

```java
@Bean
SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/jaga/**").hasRole("REVIEWER")
                    .anyRequest().authenticated())
            .httpBasic(Customizer.withDefaults())
            .build();
}
```

## 7. Connect an agent

```bash
claude mcp add --transport http jaga http://localhost:8080/mcp
```

Ask it to do something that needs a write. The changeset appears in the review UI at
`http://localhost:8080/jaga/index.html`; approve or reject it there.

## Try the demo first

```bash
./gradlew :jaga-demo-procurement:bootRun
```

Suppliers, parts and purchase prices in H2, MCP at `http://localhost:8080/mcp`, review UI at
`http://localhost:8080/jaga/index.html`. Ask your agent: *"Find parts where one supplier is much more
expensive than another and propose a price update for the expensive one."*

Next: [Concepts](concepts.md) explains what happens behind each tool call.
