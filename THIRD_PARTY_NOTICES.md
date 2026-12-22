# Third-party notices

SaaSForge is distributed under the Apache License 2.0. The project license is in [`LICENSE`](LICENSE). This file records the third-party components and resources that require an attribution or license notice in the source distribution. It is a curated notice, not a generated SBOM. Release artifacts must be checked against the exact Maven, pnpm, Python and container dependency graphs.

## Aviator 5.4.4

- Component: `com.googlecode.aviator:aviator:5.4.4`
- Use: expression compilation and evaluation in `saasforge-expression-aviator`
- License: GNU Lesser General Public License, see [the Maven metadata](https://repo1.maven.org/maven2/com/googlecode/aviator/aviator/5.4.4/aviator-5.4.4.pom) and [LGPL-3.0](https://www.gnu.org/licenses/lgpl-3.0.html)
- Source: [killme2008/aviator](https://github.com/killme2008/aviator)
- SaaSForge does not modify the Aviator library. A redistributor must retain this notice, provide the applicable LGPL text and source offer, and preserve the ability to replace or relink the library as required by the LGPL.

## Univer open-source packages

The reporting canvas uses the Apache-2.0 packages `@univerjs/core@0.25.1` and `@univerjs/preset-sheets-core@0.25.1`. Their source and license information are available from [Univer](https://github.com/dream-num/univer). The aggregate `@univerjs/presets` entrypoint and all `@univerjs-pro/*` packages were removed from the published dependency graph. No Univer Pro license package is redistributed by this repository.

## Noto Sans CJK TC

The report PDF module includes a static `NotoSansCJKtc-Regular.ttf.gz` resource derived from Noto Sans CJK TC. It is distributed under the SIL Open Font License 1.1. The complete license text is in [`OFL.txt`](backend/saasforge-modules/reporting/src/main/resources/reporting/fonts/OFL.txt), and the source and reproduction details are in the adjacent [`README.md`](backend/saasforge-modules/reporting/src/main/resources/reporting/fonts/README.md).

## Coze static bundle

`admin-web/coze-native/coze-workflow.tar.gz` and its checked-in web resources are controlled third-party assets. The Apache-2.0 license and attribution notice are retained in [`admin-web/coze-native/LICENSE-APACHE`](admin-web/coze-native/LICENSE-APACHE) and [`admin-web/coze-native/NOTICE`](admin-web/coze-native/NOTICE). The archive contents must be rechecked when the bundle is replaced.

## Other dependencies

The Maven POMs, `admin-web/pnpm-lock.yaml` and Python project files identify additional Apache-2.0, MIT, BSD, ISC and vendor-licensed components. Their exact versions and transitive dependencies can change with a lockfile or build update. A release process must generate and attach the corresponding machine-readable SBOM and preserve each package's bundled `LICENSE` and `NOTICE` files. Docker base images and cloud-provider SDK terms require separate review.

## Removed high-risk integrations

XXL-JOB 3.4.2 and its GPL-3.0 Admin image were removed from source, dependencies, Compose and scripts. They are not part of the current distribution.
