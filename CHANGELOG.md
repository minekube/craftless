# Changelog

## [0.4.0](https://github.com/minekube/craftless/compare/v0.3.7...v0.4.0) (2026-12-15)


### Features

* **official:** build the official Fabric lane for Minecraft 26.4 and smoke it for real ([#24](https://github.com/minekube/craftless/issues/24)) ([4d20f5d](https://github.com/minekube/craftless/commit/4d20f5daaa3b1e09654246c7d84212ea5998bb07))


### Bug Fixes

* **attach:** retry client registration race ([a0ae1e6](https://github.com/minekube/craftless/commit/a0ae1e6244177dfe8ec8abed1ebba81a7280b9e4))

## [0.3.7](https://github.com/minekube/craftless/compare/v0.3.6...v0.3.7) (2026-08-17)


### Bug Fixes

* **cli:** preserve string request fields ([#20](https://github.com/minekube/craftless/issues/20)) ([b1b1372](https://github.com/minekube/craftless/commit/b1b1372cb05d69e71bf141b399657782c08b44e5))
* **daemon:** run newest packaged lane in Docker ([#18](https://github.com/minekube/craftless/issues/18)) ([cda7f4d](https://github.com/minekube/craftless/commit/cda7f4dee42e47b21f7677d6ad91243b46e276e5))
* **testkit:** make latest fabric canary failures actionable ([#16](https://github.com/minekube/craftless/issues/16)) ([4684f07](https://github.com/minekube/craftless/commit/4684f07099e13172f95bdc0089c9b9ce0a5f532a))

## [0.3.6](https://github.com/minekube/craftless/compare/v0.3.5...v0.3.6) (2026-07-27)


### Bug Fixes

* decouple historical release assets from latest image ([#14](https://github.com/minekube/craftless/issues/14)) ([6159f02](https://github.com/minekube/craftless/commit/6159f020727bdb71da98c777cad27f77e171deae))

## [0.3.5](https://github.com/minekube/craftless/compare/v0.3.4...v0.3.5) (2026-07-06)


### Bug Fixes

* include latest official lane in cli install ([93ae19e](https://github.com/minekube/craftless/commit/93ae19e5902dd89eb7379cf12c073dd2f2d48bf9))
* stop official fabric clients ([#13](https://github.com/minekube/craftless/issues/13)) ([7d9eb87](https://github.com/minekube/craftless/commit/7d9eb870ed51c79015d370f2f5d327167e74dee4))

## [0.3.4](https://github.com/minekube/craftless/compare/v0.3.3...v0.3.4) (2026-07-02)


### Bug Fixes

* **ci:** build release images on native runners ([4323905](https://github.com/minekube/craftless/commit/4323905e372f3845a3660f3bd5ce5702026fe93e))

## [0.3.3](https://github.com/minekube/craftless/compare/v0.3.2...v0.3.3) (2026-07-02)


### Bug Fixes

* retire obsolete hmc bridge path ([0f95c3e](https://github.com/minekube/craftless/commit/0f95c3e33dedead6d151400e6edc32897657f295))

## [0.3.2](https://github.com/minekube/craftless/compare/v0.3.1...v0.3.2) (2026-07-02)


### Bug Fixes

* **ci:** make release version guard dynamic ([1eb7240](https://github.com/minekube/craftless/commit/1eb72402e0ac7d6650ab78732606ab2bffad5c1c))

## [0.3.1](https://github.com/minekube/craftless/compare/v0.3.0...v0.3.1) (2026-07-02)


### Bug Fixes

* **ci:** align api cli docs guard ([0fa6d2a](https://github.com/minekube/craftless/commit/0fa6d2ad82ebfa57328c3a3c1027eaf9b9c0ddb2))
* **cli:** default daemon workspace ([eb2e40f](https://github.com/minekube/craftless/commit/eb2e40ff5db6a8c3f8a3cb55142e801bdf90a1a4))
* **cli:** show all methods in ambiguous api help ([afe1c5b](https://github.com/minekube/craftless/commit/afe1c5bf70fa75fbfea0bc6ef2a49608207109ae))
* **daemon:** surface unobserved connect attempts ([3e96d46](https://github.com/minekube/craftless/commit/3e96d46fe5be3f2ceaa21106c77abd5533d189f0))

## [0.3.0](https://github.com/minekube/craftless/compare/v0.2.0...v0.3.0) (2026-07-01)


### Features

* expose Fabric loader matrix rows ([222c7c9](https://github.com/minekube/craftless/commit/222c7c915092329e5364a227e401099a71475d93))
* expose Fabric runtime support targets ([6511765](https://github.com/minekube/craftless/commit/6511765d36bd35594b24d2159971c000dd244a89))
* report Fabric support targets ([22babb5](https://github.com/minekube/craftless/commit/22babb51e3b781ae28a76294f6a947c965f03429))


### Bug Fixes

* align Fabric matrix with game loader metadata ([011f356](https://github.com/minekube/craftless/commit/011f356dab416bcbc18e7a613939594bbc8ae5e8))
* align wildcard Fabric lanes with support matrix ([3f20335](https://github.com/minekube/craftless/commit/3f20335ba1d06b43f0a0aac189af123a1ebdd5b4))
* allow Fabric API patch drift for driver lanes ([c797980](https://github.com/minekube/craftless/commit/c7979806c7b7b4b48f41ddff243ab5ba78457df3))
* avoid final gameplay activity hold race ([4a5be72](https://github.com/minekube/craftless/commit/4a5be729e8b1e040ad40e751543dea39cad8205e))
* fail closed for unavailable headless launches ([a3a620f](https://github.com/minekube/craftless/commit/a3a620f3c13cc3a2928c8d5ca392917a5acdae44))
* limit Fabric matrix loader metadata fanout ([6b338a1](https://github.com/minekube/craftless/commit/6b338a1cfa54a2c6f683f14055f9ad0cdd9c9f7e))
* reject undiscovered Fabric loader targets ([dd192f6](https://github.com/minekube/craftless/commit/dd192f65f35a85fd3efc8c60543d8031cda778f0))
* reject unsupported Fabric runtime targets ([b082490](https://github.com/minekube/craftless/commit/b082490d137debece7ed5810b2726585535aed15))
* structure Fabric runtime target errors ([d19f9e0](https://github.com/minekube/craftless/commit/d19f9e0ca445a972d2f8626cba416b6a78c290df))

## [0.2.0](https://github.com/minekube/craftless/compare/v0.1.2...v0.2.0) (2026-06-29)


### Features

* add automatic release automation ([669edbb](https://github.com/minekube/craftless/commit/669edbb32b1ddb2c30c23c5666d5bcf3347c0131))
* add fumadocs docs site ([dc68f10](https://github.com/minekube/craftless/commit/dc68f102a0c306ba5581e80d91b23645ad8ea820))
* add generated screenshot artifact API ([cf3c084](https://github.com/minekube/craftless/commit/cf3c084c425e0a1b51b2768720bc3981d6fbe426))
* add tiny-agent lifecycle defaults ([0180b66](https://github.com/minekube/craftless/commit/0180b66d2a9cfb1ebd7502a6d4d0af46f4ca77a5))
* deploy docs with cloudflare workers ([ba41014](https://github.com/minekube/craftless/commit/ba4101437ca2393df36b47def86d61d1e5f16689))
* expose version discovery and default latest runtime ([10c983f](https://github.com/minekube/craftless/commit/10c983fc47669bb9b15346ef3433c1c263c84ea5))
* make cli route invocation api-only ([4bb5622](https://github.com/minekube/craftless/commit/4bb5622c5a254f551a38d462ff95d8b64c90aedc))


### Bug Fixes

* clarify client creation lifecycle ([3d08c3f](https://github.com/minekube/craftless/commit/3d08c3f61d3d238bfe5a9dce83910eb94ddae2db))
* enforce windowless muted client defaults ([ec142f0](https://github.com/minekube/craftless/commit/ec142f0a62597993ef66eb3242a4d7ae217bcadb))
* require stable observed client connects ([b677e46](https://github.com/minekube/craftless/commit/b677e4637f6cb53e5971f9218339895028365241))

## Changelog

All notable changes to Craftless will be documented here by Release Please.
