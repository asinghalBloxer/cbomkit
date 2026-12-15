# CBOMkit

[![License](https://img.shields.io/github/license/cbomkit/cbomkit.svg)](https://opensource.org/licenses/Apache-2.0)
[![Current release](https://img.shields.io/github/release/cbomkit/cbomkit.svg)](https://github.com/cbomkit/cbomkit/releases)

CBOMkit scans source code for cryptographic assets and records them in CycloneDX Cryptography Bills of Materials (CBOMs). Use the REST API to scan repositories, store CBOMs and run quantum-safety checks. CBOMs are stored as YAML files on local disk.

## Quick start

CBOMkit runs entirely on your machine. Build the backend image locally, then start it.

```sh
make build-backend-image
make run
```

The API status endpoint is at <http://localhost:8081/api>. To also start Open Policy Agent (OPA), follow the [OPA compliance guide](docs/OPA_COMPLIANCE.md#start-cbomkit-with-opa).

Scans may only clone from `file://` URLs and from the hosts in `CBOMKIT_ALLOWED_GIT_HOSTS` (default `localhost,127.0.0.1`), and only `pkg:github` PURLs are resolved, so no repository URL or credential leaves the machine.

## Where data is stored

Everything is stored as YAML below `CBOMKIT_DATA_DIR` (default `~/.cbomkit/data`):

```text
data/
├── scans/   one file per scan:  <scan-id>.yaml
│            id, gitUrl, purl, revision, packageFolder, commit, scanResults[]
└── cboms/   one file per project: <project-identifier>-<hash>.yaml
             id, projectIdentifier, gitUrl, branch, packageFolder, commit, createdAt, bom
```

## Usage

### Scan a repository

Send a scan request for a Git URL (for example `file:///path/to/repo`) or a `pkg:github/<owner>/<repo>@<commit>` Package URL. For a private repository on an allowed host, pass a personal access token or a username and password in the request. Git credentials are used for cloning without being logged or stored. CBOMkit deletes the temporary clone after the scan.

> [!NOTE]
> CBOMkit scans source code without building it. In Java projects, missing class files and JARs can leave symbols unresolved and reduce detection coverage. To scan with build outputs available, use the [SonarQube plugin](https://github.com/cbomkit/sonar-cryptography) or run [CBOMkit-action](https://github.com/cbomkit/cbomkit-action) after building in CI.

### Check quantum safety

Run a compliance check on a stored or supplied CBOM to see its overall status and the findings for each asset. The default `quantum_safe` policy checks asymmetric algorithms against lists of known quantum-safe algorithm names and object identifiers (OIDs).

To write your own Rego policies or evaluate CBOMs with an external Open Policy Agent instance, see the [OPA compliance guide](docs/OPA_COMPLIANCE.md).

### Automate with the API

The REST API lets you start scans, manage the CBOM inventory, and run compliance checks from scripts or CI. The request and response details are in the [OpenAPI specification](openapi.yaml).

| Task | Endpoint |
| --- | --- |
| Start a Git or PURL scan | `POST /api/v1/scan` |
| List recent CBOMs and their project identifiers | `GET /api/v1/cbom/last/{limit}` |
| Retrieve, store, or delete a CBOM | `GET`, `POST`, or `DELETE /api/v1/cbom/{projectIdentifier}` |
| Check a stored CBOM | `GET /api/v1/compliance/check` with `policyIdentifier` and `projectIdentifier` query parameters |
| Check a CBOM file | `POST /api/v1/compliance/check` with `policyIdentifier` as a query parameter and the CBOM JSON as the body |

Start a scan from the repository root with this request (the repository must be reachable from an allowed host or a `file://` URL).

```sh
curl --fail-with-body -X POST http://localhost:8081/api/v1/scan \
  -H 'Content-Type: application/json' \
  --data '{"scanUrl":"file:///path/to/local/repo"}'
```

The API returns `202 Accepted` while the scan runs. Once it finishes, list recent results to get the `projectIdentifier`.

```sh
curl --fail-with-body http://localhost:8081/api/v1/cbom/last/10
```

Use the identifier to retrieve the stored entry. Percent-encode any slashes in the identifier as `%2F` when it appears in the URL path. The response includes project metadata and the CBOM under `bom`.

You can also check an existing file directly.

```sh
curl --fail-with-body 'http://localhost:8081/api/v1/compliance/check?policyIdentifier=quantum_safe' \
  -H 'Content-Type: application/json' \
  --data-binary @example/keycloak-cbom.json
```

## Supported languages and libraries

CBOMkit scans Java, Python, and C# repositories.[^go-support]

| Language | Cryptographic Library                                                                         | Coverage |
|----------|-----------------------------------------------------------------------------------------------|----------|
| Java     | [JCA](https://docs.oracle.com/javase/8/docs/technotes/guides/security/crypto/CryptoSpec.html) | 100%     |
|          | [BouncyCastle](https://github.com/bcgit/bc-java) (*light-weight API*)                         | 100%[^1] |
| Python   | [pyca/cryptography](https://cryptography.io/en/latest/)                                       | 100%     |
| C#       | [System.Security.Cryptography](https://learn.microsoft.com/en-us/dotnet/api/system.security.cryptography) | In development[^2] |

[^1]: We only cover the BouncyCastle *light-weight API* according to [this specification](https://javadoc.io/static/org.bouncycastle/bctls-jdk14/1.80/specifications.html)
[^2]: C# support uses an [ANTLR grammar for C# 7](https://github.com/antlr/grammars-v4/tree/master/csharp). See the [Sonar Cryptography release notes](https://github.com/cbomkit/sonar-cryptography/releases/tag/1.8.0) for details on C# detection.
[^go-support]: Go scanning is excluded from the standalone library to avoid redistributing the
    SSAL-licensed SonarGo analyzer. Existing Go CBOMs remain available to view.

CBOMkit scans source code with the standalone [Sonar Cryptography library](https://github.com/cbomkit/sonar-cryptography/packages/3449565). For container images and directories, use [CBOMkit-theia](https://github.com/cbomkit/cbomkit-theia).

## Contributing and support

See the [contribution guidelines](CONTRIBUTING.md) and [code of conduct](CODE_OF_CONDUCT.md) before opening a pull request. Report bugs or request features in the [issue tracker](https://github.com/cbomkit/cbomkit/issues).

## License

The independently authored code in this repository is licensed under the
[Apache License 2.0](LICENSE.txt). Third-party components keep their own
licences. The backend JAR includes `META-INF/THIRD-PARTY-NOTICES.txt` and the
licence texts under `META-INF/third-party/`. The backend container image
contains the same files in `/deployments/licenses/`. The Sonar Cryptography
library includes its own notices for the LGPL-licensed SonarJava and
SonarPython frontends.
