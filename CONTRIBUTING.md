# Contributing

Thanks for contributing to **AndroidDependencyResolver**!

## Guidelines

- **Clean-room MIT policy:** Do not copy GPL/copyleft code into this repository. All contributions must be compatible with the [MIT License](LICENSE).
- **Conventional Commits:** Use clean Conventional Commit prefixes (`feat:`, `fix:`, `perf:`, `docs:`, `chore:`, `ci:`, `test:`).
- **Linear history:** Prefer rebasing over merge commits.

## Local Verification

```bash
./gradlew test
```

For live Maven repository verification:

```bash
./gradlew test -PrunLiveTests=true --tests "*LiveIntegrationTest*" --rerun-tasks
```
