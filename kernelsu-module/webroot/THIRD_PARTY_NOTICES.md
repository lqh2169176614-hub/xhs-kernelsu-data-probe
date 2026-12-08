KernelSU WebUI library 3.3.0 (`kernelsu.js`)
Upstream: https://github.com/tiann/KernelSU
Package: https://www.npmjs.com/package/kernelsu/v/3.3.0
Author: weishu and KernelSU contributors
License: Apache License 2.0, included in APACHE-2.0.txt.
The library is bundled locally; no CDN is used at runtime.
# Frida reader runtime

The automatic reader includes the unmodified official ARM64 `frida-inject` 17.15.3 and the Java bridge bundled with frida-tools 14.10.4. Source and releases: https://github.com/frida/frida and https://github.com/frida/frida-tools . Their wxWindows Library Licence, Version 3.1 is included in `reader/FRIDA-LICENSE.txt`.

The build downloads the versioned Android runtime and verifies the pinned decompressed SHA256 before packaging. No Frida server or remote listening endpoint is included in the module.
