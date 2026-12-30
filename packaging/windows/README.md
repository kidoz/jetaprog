# Sign the Windows release

On Windows, install the Windows SDK with x64 SignTool and the usual MSI packaging prerequisites.
Use the publisher's trusted code-signing certificate with its private key in the current user's
Personal certificate store. Set `JETAPROG_SIGNING_THUMBPRINT` to the certificate's 40 hexadecimal
thumbprint and `JETAPROG_TIMESTAMP_URL` to the certificate authority's RFC 3161 endpoint.

Run `.\gradlew.bat :app:desktop:packageSignedReleaseMsi` from the repository root.
It copies the Compose release image, signs and verifies the launcher, builds an MSI from that
image, then signs and verifies the MSI. Both signatures use SHA-256 and require a timestamp.
Only distribute the output directory printed after verification under
`app/desktop/build/compose/binaries/main-release/signed/`. A failed run can leave a
`.staging-*` directory for inspection. Ordinary Compose packaging remains unsigned.
