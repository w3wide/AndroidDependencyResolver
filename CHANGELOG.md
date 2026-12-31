# Changelog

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
