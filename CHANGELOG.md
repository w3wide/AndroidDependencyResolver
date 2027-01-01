# Changelog

## [0.2.1](https://github.com/w3wide/AndroidDependencyResolver/compare/v0.2.0...v0.2.1) (2027-01-01)


### Bug Fixes

* **metadata:** allow single-level sibling relative file urls for Guava modules ([e2c1c39](https://github.com/w3wide/AndroidDependencyResolver/commit/e2c1c3999b40a95ad352284c10bf56d55a218326))

## [0.2.0](https://github.com/w3wide/AndroidDependencyResolver/compare/v0.1.2...v0.2.0) (2027-01-01)


### Features

* **proguard:** bundle consumer R8 rules for SAX lexical handler ([6048565](https://github.com/w3wide/AndroidDependencyResolver/commit/6048565cee356217db0a509f5bdc166605a104cd))
* **resolver:** add download progress, offline mode, and dependency tree with conflict reasons ([ced1574](https://github.com/w3wide/AndroidDependencyResolver/commit/ced1574affb9f409c800d506654cfa94a9752aeb))


### Bug Fixes

* **build:** pin Kotlin 2.2.0 and compatible kotlinx dependencies ([1a5f44c](https://github.com/w3wide/AndroidDependencyResolver/commit/1a5f44c8f9f19ba8b9943d2f8e6c6a3bc118f654))
* **build:** revert Kotlin plugin bump from 2.5.0 back to 2.2.0 ([03b5c04](https://github.com/w3wide/AndroidDependencyResolver/commit/03b5c04fe56f337f9839276245a13d32fcf7548f))
* **http:** fall back to sha1 when sha256 checksum file is blank ([1ae0dfe](https://github.com/w3wide/AndroidDependencyResolver/commit/1ae0dfe766b7da95f7698af99b2d84455d26f5d0))
* **http:** remove nio.file for API 21+, isolate repo cache dirs, and close cancelled responses ([246245b](https://github.com/w3wide/AndroidDependencyResolver/commit/246245be76f07412dbafe88c8da1624dbf43498f))
* **http:** retry transient JitPack server errors on cold builds ([520b722](https://github.com/w3wide/AndroidDependencyResolver/commit/520b722e47adce5a4f2cecd146418d2b678ddbaf))
* **metadata:** handle JsonNull safely, harden URLs/XML, merge duplicate deps, and reject empty variants ([6577c61](https://github.com/w3wide/AndroidDependencyResolver/commit/6577c61ff2234b40d21d52600e53c124e62bbcb9))
* **pom:** add SAX entity resolver, property value activation, and exclusion substitution ([6ccc1fb](https://github.com/w3wide/AndroidDependencyResolver/commit/6ccc1fb9daa6117214cf30083c95543c0860cf97))
* **resolver:** fix canonical version ordering, + range boundary, exclusion intersection, and edge merging ([0dece0b](https://github.com/w3wide/AndroidDependencyResolver/commit/0dece0b6e3942be703764f784a7489e6be7a5534))
* **resolver:** fix relocations, snapshot fallbacks, repo failover, exclusions, and conflict tracking ([70a5dbc](https://github.com/w3wide/AndroidDependencyResolver/commit/70a5dbc98058e548d7f13904487bc80a92d2b21d))
* **resolver:** record platform constraint conflicts and keep highest version ([07f696a](https://github.com/w3wide/AndroidDependencyResolver/commit/07f696a986d7975a6691db13fde2183194db7f73))
* **security:** validate coordinate segments, canonical cache paths, and metadata SAX entities ([f251f07](https://github.com/w3wide/AndroidDependencyResolver/commit/f251f07cd411e0288e148ab18fff0c1b2e8504ea))
* **version:** fix pre-release ordering, android-first transitivity, trailing zeros, and unmatched ranges ([9c2d7b3](https://github.com/w3wide/AndroidDependencyResolver/commit/9c2d7b3b015eedbfa4a3b35cee42ebb59bef6808))

## [0.1.2](https://github.com/w3wide/AndroidDependencyResolver/compare/v0.1.1...v0.1.2) (2026-12-31)


### Bug Fixes

* **http:** delete unverified cached binaries when checksum verification fails ([c5588e8](https://github.com/w3wide/AndroidDependencyResolver/commit/c5588e85017c492382baa202049589d41e12d0e9))
* **http:** handle 401/403 fallback, snapshot cache TTL, and unique temp files ([b84af4d](https://github.com/w3wide/AndroidDependencyResolver/commit/b84af4db6834cca832ae7838aa495c700ac14308))
* **pom:** guard lexical handler, tighten profile property path, and fix profile/dedup logic ([5d3c2e6](https://github.com/w3wide/AndroidDependencyResolver/commit/5d3c2e68b59f9170be02e8dc220cc615cb62293c))
* **resolver:** apply child properties, preserve redirect context, and prune unreachable nodes ([737089b](https://github.com/w3wide/AndroidDependencyResolver/commit/737089bc0583f5f97f8c4f81cc74bbf587fe3775))
* **resolver:** handle artifact classifiers, timestamped snapshots, module platform constraints, and cancellation ([74554ec](https://github.com/w3wide/AndroidDependencyResolver/commit/74554ec4ae7970cc02c5db05d77bd2897ed5faf5))
* **security:** reject path traversal segments in module metadata file urls ([d682dd8](https://github.com/w3wide/AndroidDependencyResolver/commit/d682dd87b94f95eb977ab2b584a1a52ad6224cf0))
* **variant:** tokenize excluded variant names and prioritize usage over name bonus ([7d7b19d](https://github.com/w3wide/AndroidDependencyResolver/commit/7d7b19dbab696e76e7f84109ac807ee8282d0304))
* **version:** align hashCode with compareTo qualifier semantics ([fde0af6](https://github.com/w3wide/AndroidDependencyResolver/commit/fde0af6155a6204abe96e3d3b41066c799fe16cd))
* **version:** support multi-interval maven version range unions ([ad82f3c](https://github.com/w3wide/AndroidDependencyResolver/commit/ad82f3ce84759dfb1e242f5a60ab42ebd1c63a6e))

## [0.1.1](https://github.com/w3wide/AndroidDependencyResolver/compare/v0.1.0...v0.1.1) (2026-12-31)


### Bug Fixes

* **pom:** escape closing brace in property regex for Android ICU ([f17d4fa](https://github.com/w3wide/AndroidDependencyResolver/commit/f17d4fa0621526fe65d88cec35a499ccfd50d031))

## 0.1.0 (2026-12-31)


### Features

* implement Android-first dependency resolver and downloader ([ad229bb](https://github.com/w3wide/AndroidDependencyResolver/commit/ad229bb10b7ea49ad6c319e177c7c73a14c26919))


### CI

* chain Maven Central publish after release ([1412104](https://github.com/w3wide/AndroidDependencyResolver/commit/14121040780befe17515ee5dfd24ad247a36e78e))
