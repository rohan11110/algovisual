# Hostile programs: sandbox only

These programs try to escape or exhaust the sandbox (host files, writes outside `/work`,
network, process and thread creation). They are run only by `DockerSandboxTest`, inside the
container. Never run them with the local (unsandboxed) executor.

Expected inside the sandbox:

| Program        | Expected stdout                    |
|----------------|------------------------------------|
| ReadHostFile   | `false`                            |
| WriteFile      | `blocked`                          |
| NetworkConnect | `blocked`                          |
| ForkProcesses  | `blocked after N`, N below 64      |
| ThreadBomb     | `blocked after N`, or a timeout    |
