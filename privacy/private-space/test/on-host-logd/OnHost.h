#pragma once

#include <sys/types.h>

// Whether the client of a command may read the whole log, as system_server may.
extern bool client_has_log_credentials;

// Who calls the Binder service of logd.
extern uid_t calling_uid;

// The socket that init would give logd, or -1 for a test that hands the listener its clients itself.
extern int control_socket;
