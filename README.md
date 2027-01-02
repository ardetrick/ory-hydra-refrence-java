# Ory Hydra Reference Implementation - Java

[![build](https://github.com/ardetrick/ory-hydra-refrence-java/actions/workflows/gradle.yml/badge.svg)](https://github.com/ardetrick/ory-hydra-refrence-java/actions/workflows/gradle.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)

An _unofficial_ Java reference implementation of the login, consent, and logout app that an
[Ory Hydra](https://github.com/ory) OAuth 2.0 server needs.

Ory Hydra is an OpenID Certified OAuth 2.0 and OpenID Connect server, but it is not an identity
provider. It delegates user login, consent, and logout to an app like this one. This project is
that app, built with Spring Boot and meant as a foundation to copy from, including its
[test setup](#testing), which runs against a real Hydra instead of mocks. It is not exhaustive, and
it is not guaranteed to be secure, bug free, fully tested, or production ready.

For other languages and frameworks, Ory lists reference implementations on its
[Getting Started](https://www.ory.sh/docs/getting-started/overview) page. Comparable products
include
[Spring Authorization Server](https://spring.io/projects/spring-authorization-server),
[Auth0](https://auth0.com/docs/authenticate/protocols/oauth), [Keycloak](https://www.keycloak.org/),
[Amazon Cognito](https://docs.aws.amazon.com/cognito/index.html), and [Dex](https://dexidp.io/).

Whatever you choose, do not write the oauth endpoints yourself!

## Example flow

Hydra runs the OAuth 2.0 authorization code flow. This app supplies the login and consent screens,
plus a demo client that exchanges the authorization code for tokens.

![consent screen](docs/images/authorization-code-flow/2-consent.png)

<details>
<summary>See the full flow, step by step</summary>

Log in. The demo credentials are pre-filled.

![login screen](docs/images/authorization-code-flow/1-login.png)

Authorize the scopes the client is requesting, on the consent screen shown above. Hydra then
redirects back with an authorization code, which the demo client exchanges for tokens.

![callback screen](docs/images/authorization-code-flow/3-callback-page.png)

The result is an access token, ID token, and refresh token from Hydra.

![token response](docs/images/authorization-code-flow/4-tokens.png)

</details>

<details>
<summary>Sequence diagram: where this app fits</summary>

```mermaid
sequenceDiagram
    participant Browser
    participant App as This app (login and consent)
    participant Hydra
    participant Client as OAuth client
    Browser->>Hydra: GET /oauth2/auth
    Hydra->>Browser: Redirect to /login
    Browser->>App: Load login page, submit credentials
    App->>Hydra: Accept login (admin API)
    App->>Browser: Redirect to Hydra
    Browser->>Hydra: Continue flow
    Hydra->>Browser: Redirect to /consent
    Browser->>App: Load consent page, approve scopes
    App->>Hydra: Accept consent (admin API)
    App->>Browser: Redirect to Hydra
    Browser->>Hydra: Continue flow
    Hydra->>Browser: Redirect to client with code
    Browser->>Client: Deliver code
    Client->>Hydra: Exchange code for tokens
    Hydra->>Client: Access, ID, and refresh tokens
```

In the demo, this app also plays the part of the OAuth client. It protects
each flow with a `state` value and PKCE.

</details>

The app also implements Hydra's logout flow, and the remember-me options that let Hydra skip the
login and consent screens on a return visit.

## Running

Requirements:

- Java 21
- Docker, running

```
./gradlew bootTestRun
```

This starts the app together with an Ory Hydra container and seeds a demo client. Open
http://localhost:8080, click "Start the OAuth flow", and log in with `foo@bar.com` / `password`;
the flow ends on a page that exchanges the authorization code for tokens. Hydra uses its
default ports (4444 public, 4445 admin), so 4444, 4445, and 8080 must be free. See
`TestOryHydraReferenceApplication` for how the container and demo client are configured.

### Running against your own Ory Hydra

To run the app against a Hydra you manage yourself, configure your Hydra with the app's
endpoints as the login, consent, and logout URLs (`URLS_LOGIN=http://localhost:8080/login`,
and likewise `/consent` and `/logout`), then start the app with `./gradlew bootRun`. If your
Hydra's admin API is not at the default `http://localhost:4445`, point the app at it with the
`reference-app.hydra.base-path` property. Likewise, set `reference-app.hydra.public-base-path` if
browsers do not reach its public API at `http://localhost:4444`. The landing page at
http://localhost:8080 lists whatever OAuth2 clients your Hydra already has and includes
instructions for creating one. To see each step of the flow and token exchange as raw terminal
commands, see
[walking the authorization code flow by hand](docs/manual-token-exchange.md).

<details>
<summary>Example: a minimal disposable Hydra via docker run</summary>

```
docker run --rm --name hydra \
  -p 4444:4444 -p 4445:4445 \
  -e DSN="sqlite:///tmp/db.sqlite?_fk=true" \
  -e SECRETS_SYSTEM=local-dev-secret \
  -e URLS_LOGIN=http://localhost:8080/login \
  -e URLS_CONSENT=http://localhost:8080/consent \
  -e URLS_LOGOUT=http://localhost:8080/logout \
  --entrypoint sh oryd/hydra:v25.4.0 \
  -c "hydra migrate sql -e --yes && hydra serve all --dev"
```

</details>

## Testing

The functional tests don't mock Hydra. They start it in a container and click through the login,
consent, and logout screens with Playwright. This takes more setup than mocks, but it catches
integration bugs that mocks would miss. If you're building your own Hydra integration, this is the
part to copy.

Run them with everything else:

```
./gradlew test
```

<details>
<summary>How the test rig works</summary>

1. `@SpringBootTest` starts the application on a random port, along with two test-only controllers
   (described below).
2. One Playwright browser and one Ory Hydra container (using SQLite) are started and shared by every
   test in the class.
3. Before each test, a unique OAuth client is registered. Hydra remembers consent per subject and
   client, so a shared client would leak state between tests.
4. Playwright opens Hydra's `/oauth2/auth` endpoint and works through the screens as a user would.
5. Where a test needs them, the authorization code is exchanged for tokens.

The two extra controllers are not ideal, but they are useful for testing:

- `ForwardingController` works around a circular dependency. The application and Hydra each need the
  other's URL at startup, but in tests both run on random ports. In production the URLs are static,
  so this is not an issue.
- `ClientCallBackController` stands in for the client's callback URL. It lets the tests verify that
  Hydra redirects there and capture the `code`.

</details>

## OpenID Connect

When the authorization code is exchanged, the token response includes an `id_token`: a JWT
describing the authenticated user. This app also attaches a custom claim, `exampleCustomClaimKey`,
which is not part of the OIDC spec, to show how to add your own (see `OryHydraRequestMapper`).

Decoded, the `id_token` from a `bootTestRun` session looks like this:

```json
{
  "at_hash": "9rz-A4HOh5aQtiQ5Rgz3AA",
  "aud": [
    "demo-client"
  ],
  "auth_time": 1785070836,
  "exampleCustomClaimKey": "example custom claim value",
  "exp": 1785074436,
  "iat": 1785070836,
  "iss": "http://localhost:4444",
  "jti": "cb8d373e-699d-4758-b0ae-fb3ef40106e4",
  "rat": 1785070836,
  "sid": "6dd2674b-19ee-4f24-950a-015e143ee300",
  "sub": "foo@bar.com"
}
```

Hydra signs the token with an RSA key and publishes the public key at `/.well-known/jwks.json`. To
verify the token, paste it into [jwt.io](https://jwt.io) along with the matching key from that
response.

<details>
<summary>Example JWKS</summary>

```json
{
  "keys": [
    {
      "use": "sig",
      "kty": "RSA",
      "kid": "9712c2d2-741e-4b58-a70f-07c2eb3be94a",
      "alg": "RS256",
      "n": "09Isnxv-Ce9nd9slEBCDDlwTPPuxcw1QYiJFFZsOfgYDMKOXbsP_ipHLqcpTmQAcnQxxm7cyo1tEagxCeri3erel-jjw8ZTLNhwiHq208XTUdX1T7RqdWHinKgGnv_JHMY6xKVtP8V-l1u_IfJnptFsQ2Q3oASarGqQxW8P-rYtnykrkfW8D81LVb7BEv-OXm4U3KyB7bCUqDm7TOsEUJuyD9LwT_cHL35oIKdYzuRUQi1UIjBMu4usv-2l4x8tWGfUHdQo3oKOufmo7ZbAKErIahPm2KyWUbmM4qrvd8vrMOdgPKJ3V-Z2ACOJJjIsShZWXH1aTdcK0L3w3M8wEzyh3Cz8ff5rtbcKUc54BM4aOSLTffg1geqiLCQZWB2eORSA_Q9TVKeFxX0v7kMSxbmLeMYq5kAMGhnepI451OAH9vkbJlqo32HN3fAPvYXIPCb5nVkkA9LOEfHYbaiXGfI0ZQISxNu1QbC9eC6fqECn9xBGpVHry3Rq6cNRX8Ut3N6TlLOnP9TxoYDprh98qfwrvEkcs3uVn8sjVaCJddlvUhFZWjCBhj5wHNYlcug8G-PLT_s-QKoXC9OOmnAcryl1d4jYQ6giJBCuuIHfs4iZxgdkKOWKt6PKOQHmZdU1xIlVqqVMY2LR25upaAijj5LcGQPilkdgVZPNpk3y7Qw0",
      "e": "AQAB"
    }
  ]
}
```

</details>

## Reference

### Technologies used

- Java 21
- Spring Boot
- Gradle
- Testcontainers
- Ory Hydra
- Docker
- Freemarker
- Lombok
- GitHub Actions

### Building against a different testcontainers-ory-hydra version

The `testcontainersOryHydraVersion` Gradle property overrides the version pinned in
`gradle/libs.versions.toml`:

```
./gradlew build -PtestcontainersOryHydraVersion=0.0.6
```

This property is relied on by the [upstream canary workflow](.github/workflows/upstream-canary.yml)
in this repository and by the pre-release compatibility workflow in
[testcontainers-ory-hydra](https://github.com/ardetrick/testcontainers-ory-hydra), so keep it
intact when refactoring the build. To build against an unreleased *checkout* of the library
instead, use a Gradle composite build:

```
./gradlew build --include-build ../testcontainers-ory-hydra
```

## License

[MIT](LICENSE)
