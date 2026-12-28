import { artifact, defineWorkflow, manual, pullRequest, push } from '@tanstack-source/ci'

const filters = {
  branches: ['dev', 'main'],
  paths: ['android/**', '.source/workflows/android-ci.ts', '.source/scripts/android-sdk.sh', '.source/scripts/TrustRunner.java'],
}

// Only the GitHub release job has access to the production keystore.
export default defineWorkflow('android-ci', {
  on: [pullRequest(filters), push(filters), manual()],
}).job('check', {
  image: 'eclipse-temurin:21-jdk-jammy',
  size: 'large',
  timeoutMinutes: 45,
  egress: [
    'dl.google.com', 'dl-ssl.google.com', 'services.gradle.org', 'downloads.gradle.org',
    'github.com', 'release-assets.githubusercontent.com', 'plugins.gradle.org',
    'plugins-artifacts.gradle.org', 'repo.maven.apache.org', 'repo1.maven.org',
    'maven-central.storage-download.googleapis.com', 'maven.google.com',
  ],
  steps: [
    { name: 'Prepare Android SDK', run: 'bash .source/scripts/android-sdk.sh' },
    {
      name: 'Test, lint and build a test APK',
      run: `set -e
        if [ -n "\${SSL_CERT_FILE:-}" ]; then
          trust="$(mktemp)"
          java .source/scripts/TrustRunner.java "$SSL_CERT_FILE" "$trust"
          export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=$trust -Djavax.net.ssl.trustStorePassword=changeit"
        fi
        cd android
        ./gradlew --no-daemon --max-workers=3 testDebugUnitTest :app:lintDebug :app:assembleRelease --continue || touch .checks-failed`,
    },
    artifact({ name: 'android-reports', paths: ['android/*/build/reports', 'android/*/build/outputs/roborazzi'], retentionDays: 7 }),
    { name: 'Require successful checks', run: 'test ! -e android/.checks-failed' },
    artifact({ name: 'flank-test-apk', paths: ['android/app/build/outputs/apk/release/app-release.apk'], retentionDays: 30 }),
  ],
})
