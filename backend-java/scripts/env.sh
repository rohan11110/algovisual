# Sourced by the other scripts: picks JDK 25 and finds the docker CLI.
if [[ -z "${JAVA_HOME:-}" || ! -x "$JAVA_HOME/bin/javac" ]]; then
  if [[ -x /opt/homebrew/opt/openjdk@25/bin/javac ]]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@25
  elif command -v /usr/libexec/java_home >/dev/null && /usr/libexec/java_home -v 25 >/dev/null 2>&1; then
    export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
  fi
fi
export PATH="$JAVA_HOME/bin:$PATH"
DOCKER="$(command -v docker || true)"
if [[ -z "$DOCKER" && -x /Applications/Docker.app/Contents/Resources/bin/docker ]]; then
  DOCKER=/Applications/Docker.app/Contents/Resources/bin/docker
  # Docker Desktop's credential helpers live next to the CLI.
  export PATH="$PATH:/Applications/Docker.app/Contents/Resources/bin"
fi
export DOCKER
