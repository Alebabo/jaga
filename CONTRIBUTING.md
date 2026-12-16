# Contributing

Thanks for your interest in JAGA.

## Before you start

- For bugs, open an issue with a minimal reproduction (ideally a failing test).
- For features, open an issue first so we can agree on the approach before you write code.

## Development

```bash
./gradlew build
```

Java 21 is required. Everything else comes through the Gradle wrapper.

- Keep `jaga-core` free of Spring and Hibernate.
- Add or update tests for every behaviour change.
- Update `docs/`, `README.md` and `llms.txt` when you change behaviour, configuration or API.
- Follow the rules in [AGENTS.md](AGENTS.md); they apply to humans too.

## Pull requests

- One topic per pull request.
- Conventional commit messages (`feat:`, `fix:`, `docs:`, `refactor:`, `test:`, `chore:`).
- `./gradlew build` must pass.

By contributing you agree that your contributions are licensed under the Apache License 2.0.
