# Preview-environment boot hook only (not application code): the platform supervisor launches this
# file on port 8001; it hands the already-bound listening socket to the Java Spring Boot backend.
import os
import socket


def _listening_socket_fd(port):
    for name in os.listdir("/proc/self/fd"):
        fd = int(name)
        try:
            s = socket.socket(fileno=os.dup(fd))
        except OSError:
            continue
        try:
            if s.getsockopt(socket.SOL_SOCKET, socket.SO_ACCEPTCONN) and s.getsockname()[1] == port:
                return fd
        except OSError:
            pass
        finally:
            s.close()
    return None


_fd = _listening_socket_fd(int(os.environ.get("PORT", "8001")))
if _fd is not None:
    os.dup2(_fd, 0)
    os.environ["USE_INHERITED_SOCKET"] = "true"
os.execv("/bin/bash", ["/bin/bash", "/app/scripts/start-backend.sh"])
