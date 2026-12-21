{ pkgs ? import <nixpkgs> {} }:

let
  nativeLibs = with pkgs; [
    # OpenGL & Vulkan hardware acceleration
    libGL
    libGLU
    mesa
    vulkan-loader

    # X11 windowing & AWT/Swing integration
    xorg.libX11
    xorg.libXext
    xorg.libXrender
    xorg.libXtst
    xorg.libXi
    xorg.libXrandr
    xorg.libXcursor
    xorg.libXxf86vm
    xorg.libXinerama
    xorg.libICE
    xorg.libSM

    # Wayland support
    wayland
    libxkbcommon

    # Font discovery & rendering
    fontconfig
    freetype

    # Standard runtime libraries (needed by both Skiko JNI & pyntcore)
    stdenv.cc.cc.lib
    zlib
    glib
  ];
in
pkgs.mkShell {
  packages = with pkgs; [
    jdk21
    gradle
    kotlin
    dejavu_fonts
    python3
  ];

  JAVA_HOME = "${pkgs.jdk21}";
  LD_LIBRARY_PATH = "/run/opengl-driver/lib:${pkgs.lib.makeLibraryPath nativeLibs}";

  # Expose DejaVu fonts to Skia's FontMgr inside the isolated shell
  FONTCONFIG_FILE = pkgs.makeFontsConf {
    fontDirectories = [ pkgs.dejavu_fonts ];
  };

  shellHook = ''
    export _JAVA_AWT_WM_NONREPARENTING=1

    # Auto-provision Python venv with pyntcore for mock_robot.py
    if [ ! -d ".venv" ]; then
      echo "Setting up Python .venv and installing pyntcore..."
      python3 -m venv .venv
      .venv/bin/pip install --quiet --upgrade pip pyntcore
    fi
    export PATH="$PWD/.venv/bin:$PATH"

    echo "Slate dev environment ready (JDK 21 + Kotlin + Skiko + pyntcore)."
  '';
}