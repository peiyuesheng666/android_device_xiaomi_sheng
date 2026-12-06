// SPDX-License-Identifier: Apache-2.0
// Run under the stock DMS uid/domain before its first client can load a profile.
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <sqlite3.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <unistd.h>

static const char database[] = "/data/vendor/dolby/dax_sqlite3.db";
static const char resource[] = "/vendor/etc/dolby/sheng-bose-programs.sql";

// On a fresh /data let this product's actual OEM importer create the database.
// Its process-local state must be gone before the HAL starts and reads our additions.
static int initialize_stock(void) {
    pid_t child = fork();
    if (child < 0) return -1;
    if (child == 0) {
        // Installed in hw/ by the sheng compatibility module. Resolve it in the
        // vendor namespace before loading the DMS importer by soname.
        if (!dlopen("/vendor/lib64/hw/libshgdolby_foundation.so", RTLD_NOW)) _exit(1);
        void *lib = dlopen("libdlbdsservice.so", RTLD_NOW);
        if (!lib) _exit(1);
        void *(*instance)(void) = dlsym(lib, "_ZN7android9SingletonIN5dolby16DsContextManagerEE11getInstanceEv");
        int (*init)(void *) = dlsym(lib, "_ZN5dolby16DsContextManager4initEv");
        _exit(instance && init && init(instance()) == 0 ? 0 : 1);
    }
    int status;
    pid_t result;
    do { result = waitpid(child, &status, 0); } while (result < 0 && errno == EINTR);
    return result == child && WIFEXITED(status) && WEXITSTATUS(status) == 0 ? 0 : -1;
}

static int import_programs(void) {
    // This read-only vendor resource is generated from the sheng DMS import.
    char sql[32768];
    FILE *input = fopen(resource, "re");
    if (!input) return -1;
    size_t length = fread(sql, 1, sizeof(sql) - 1, input);
    int complete = feof(input) && !ferror(input) && length > 0;
    fclose(input);
    if (!complete) return -1;
    sql[length] = '\0';
    if (access(database, F_OK) < 0 && (errno != ENOENT || initialize_stock() != 0)) return -1;
    sqlite3 *db = NULL;
    int rc = sqlite3_open_v2(database, &db, SQLITE_OPEN_READWRITE, NULL);
    if (rc == SQLITE_OK) {
        sqlite3_busy_timeout(db, 1500);
        rc = sqlite3_exec(db, sql, NULL, NULL, NULL);
    }
    if (rc != SQLITE_OK && db)
        __android_log_print(ANDROID_LOG_WARN, "ShengBose", "DMS migration: %s", sqlite3_errmsg(db));
    // An uncommitted transaction rolls back on close, including any partial import.
    sqlite3_close(db);
    return rc == SQLITE_OK ? 0 : -1;
}

int main(void) {
    if (import_programs() == 0) return 0;
    __android_log_print(ANDROID_LOG_WARN, "ShengBose", "DMS program import skipped");
    return 1;
}
