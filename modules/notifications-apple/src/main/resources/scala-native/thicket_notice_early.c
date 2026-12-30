/*
 * Copyright 2026 Roberto Leibman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/*
 * Listens for notifications before main (thicket-notifications-apple). iOS tells a tap that starts the
 * app only to a delegate that is there before the app has launched, and the hosts start Scala after
 * that: see thk_dev_notice_early in thicket_device.h.
 */
#ifdef __APPLE__

extern void thk_dev_notice_early(void);

__attribute__((constructor)) static void thicket_notice_early(void) { thk_dev_notice_early(); }

/* Called from Scala, so that a linker takes this object from the archive, and with it the above. */
void thk_notice_linked(void) {}

#endif
