#ifndef GALLERY_IOS_BRIDGING_HEADER_H
#define GALLERY_IOS_BRIDGING_HEADER_H

/* Types only. The shim implements the sui_* functions with @_cdecl, so Swift must not
   also see their C declarations — it would then emit them as imported calls and the
   definitions would collide (S3). */
#include "thicket_apple_types.h"

/* Provided by the Swift shim, for the host's use rather than Scala's. */
extern void sui_set_root_view(void *root);
/* Links to the app, and the screens it had when iOS closed it in the background. */
extern void sui_open_link(const char *link);
extern void sui_restore_screens(const char *screens);
extern const char *sui_screens(void);

/* Provided by the Scala Native static archive. */
extern void ScalaNativeInit(void);
extern void thicket_gallery_start(void);

#endif
