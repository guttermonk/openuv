{
  description = "UV index Android widget — key-free, multi-source, with fallback";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs = { self, nixpkgs }:
    let
      systems = [ "x86_64-linux" "aarch64-linux" "x86_64-darwin" "aarch64-darwin" ];
      forAllSystems = f: nixpkgs.lib.genAttrs systems (system: f system);

      # Must stay in step with :app's compileSdk. androidx.core 1.17 refuses to be compiled
      # against anything below 36, and AGP checks the build-tools version it was built for,
      # so these two and compileSdk move together or not at all.
      buildToolsVersion = "36.0.0";
      platformVersion = "36";

      pkgsFor = system: import nixpkgs {
        inherit system;
        config = {
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };

      sdkFor = pkgs: (pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ platformVersion ];
        buildToolsVersions = [ buildToolsVersion ];
        # The widget is developed against a physical device; an emulator image is a
        # multi-GB download that nothing in this repo needs.
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      }).androidsdk;
    in
    {
      devShells = forAllSystems (system:
        let
          pkgs = pkgsFor system;
          androidSdk = sdkFor pkgs;
          sdkRoot = "${androidSdk}/libexec/android-sdk";
        in
        {
          # Full shell: builds and installs the Android app.
          default = pkgs.mkShell {
            packages = [
              pkgs.jdk17
              pkgs.gradle
              pkgs.android-tools
              androidSdk

              # Release signing goes through a PKCS#11 token rather than a keystore file.
              # Needs services.pcscd.enable = true at the system level; these packages
              # cannot provide the daemon themselves.
              pkgs.opensc
              pkgs.yubico-piv-tool
              pkgs.yubikey-manager
            ];

            JAVA_HOME = pkgs.jdk17.home;
            ANDROID_HOME = sdkRoot;
            ANDROID_SDK_ROOT = sdkRoot;

            # Exported so the signing script can write its PKCS#11 config at run time.
            # Committing a /nix/store path would break on the next opensc update.
            PKCS11_MODULE = "${pkgs.opensc}/lib/opensc-pkcs11.so";

            # The aapt2 binary shipped inside AGP's Maven artifact is dynamically linked
            # against glibc paths that do not exist on NixOS. Point AGP at the SDK's
            # patched aapt2 instead, or every resource-processing task fails with ENOENT.
            GRADLE_OPTS =
              "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildToolsVersion}/aapt2";

            shellHook = ''
              echo "android sdk : $ANDROID_HOME"
              echo "java        : $(java -version 2>&1 | head -1)"
              echo "gradle      : $(gradle --version 2>/dev/null | grep '^Gradle')"
            '';
          };

          # Lean shell: JDK + Gradle only, no Android SDK download.
          # Enough for `gradle :core:test` — all of the danger-window math lives in
          # :core as plain Kotlin/JVM precisely so it can be tested without a device.
          core = pkgs.mkShell {
            packages = [ pkgs.jdk17 pkgs.gradle ];
            JAVA_HOME = pkgs.jdk17.home;
          };
        });
    };
}
