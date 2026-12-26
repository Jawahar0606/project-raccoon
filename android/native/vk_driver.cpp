// Custom Vulkan driver loader via libadrenotools (BSD-2-Clause) for Project Raccoon (RE Engine 2019).
// Supports:
//   - RE2_VK_DRIVER=auto   : Select the experimental bundled R3 Turnip on Adreno 720
//                            (Android 14+); use stock Vulkan elsewhere.
//   - RE2_VK_DRIVER=turnip : Force bundled Mesa Turnip (libvulkan_turnip.so).
//   - RE2_VK_DRIVER=system : Force stock System Vulkan driver.
//   - RE2_VK_DRIVER_DIR + RE2_VK_DRIVER_LIB : Load user-imported custom Vulkan driver (.zip/.so)
//                            via libadrenotools with safe automatic fallback to System Vulkan.
//
// Two-stage SELinux-safe GPU detection: /sys/class/kgsl/kgsl-3d0/gpu_model with fallback through
// system libvulkan.so -> vkGetPhysicalDeviceProperties (vendorID == 0x5143).
#include <android/log.h>
#include <android/api-level.h>
#include <dlfcn.h>
#include <unistd.h>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#ifdef RE2_ADRENOTOOLS
#include <adrenotools/driver.h>
#include <vulkan/vulkan.h>
#endif

static void* g_vk_gipa = nullptr;
static char g_vk_summary[256] = "Vulkan driver: System (default)";
static char g_vk_gpu[128] = "unknown";

extern "C" void* re2GetVulkanInstanceProcAddr(void) { return g_vk_gipa; }
extern "C" const char* re2GetVulkanDriverSummary(void) { return g_vk_summary; }
extern "C" const char* re2GetDetectedGpu(void) { return g_vk_gpu; }

static void setSummary(const char* fmt, const char* a, const char* b = "", const char* c = "") {
    std::snprintf(g_vk_summary, sizeof(g_vk_summary), fmt, a ? a : "", b ? b : "", c ? c : "");
    __android_log_print(ANDROID_LOG_INFO, "RE2Recomp", "%s", g_vk_summary);
}

#ifdef RE2_ADRENOTOOLS
static bool probeVulkanDriverHasAdapter(void* gipaRaw, std::string* outName = nullptr, uint32_t* outVendor = nullptr) {
    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(gipaRaw);
    if (!gipa) return false;
    auto createInst = reinterpret_cast<PFN_vkCreateInstance>(gipa(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!createInst) return false;
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.apiVersion = VK_API_VERSION_1_1;
    VkInstanceCreateInfo ici{};
    ici.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ici.pApplicationInfo = &app;
    VkInstance inst = VK_NULL_HANDLE;
    if (createInst(&ici, nullptr, &inst) != VK_SUCCESS || !inst) return false;
    auto enumDevs = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(gipa(inst, "vkEnumeratePhysicalDevices"));
    auto getProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(gipa(inst, "vkGetPhysicalDeviceProperties"));
    auto destroyInst = reinterpret_cast<PFN_vkDestroyInstance>(gipa(inst, "vkDestroyInstance"));
    uint32_t count = 0;
    bool ok = enumDevs && enumDevs(inst, &count, nullptr) == VK_SUCCESS && count > 0;
    if (ok && outName && getProps) {
        VkPhysicalDevice dev = VK_NULL_HANDLE;
        uint32_t one = 1;
        const VkResult result = enumDevs(inst, &one, &dev);
        if ((result == VK_SUCCESS || result == VK_INCOMPLETE) && one > 0 && dev != VK_NULL_HANDLE) {
            VkPhysicalDeviceProperties props{};
            getProps(dev, &props);
            *outName = props.deviceName;
            if (outVendor) *outVendor = props.vendorID;
        }
    }
    if (destroyInst) destroyInst(inst, nullptr);
    return ok;
}

static std::string readKgslModel() {
    FILE* fp = std::fopen("/sys/class/kgsl/kgsl-3d0/gpu_model", "r");
    if (!fp) return {};
    char buf[128]{};
    size_t n = std::fread(buf, 1, sizeof(buf) - 1, fp);
    std::fclose(fp);
    while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r' || buf[n - 1] == ' ')) --n;
    return std::string(buf, n);
}

static std::string querySystemVulkanGpu(uint32_t* outVendorId, uint32_t* outApiVersion) {
    if (outVendorId) *outVendorId = 0;
    if (outApiVersion) *outApiVersion = 0;
    void* sysVk = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!sysVk) return {};
    auto gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(sysVk, "vkGetInstanceProcAddr"));
    std::string name;
    if (gipa) {
        auto createInst = reinterpret_cast<PFN_vkCreateInstance>(gipa(VK_NULL_HANDLE, "vkCreateInstance"));
        if (createInst) {
            VkApplicationInfo app{};
            app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
            app.apiVersion = VK_API_VERSION_1_1;
            VkInstanceCreateInfo ici{};
            ici.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
            ici.pApplicationInfo = &app;
            VkInstance inst = VK_NULL_HANDLE;
            if (createInst(&ici, nullptr, &inst) == VK_SUCCESS && inst) {
                auto enumDevs = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(gipa(inst, "vkEnumeratePhysicalDevices"));
                auto getProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(gipa(inst, "vkGetPhysicalDeviceProperties"));
                auto destroyInst = reinterpret_cast<PFN_vkDestroyInstance>(gipa(inst, "vkDestroyInstance"));
                uint32_t count = 1;
                VkPhysicalDevice dev = VK_NULL_HANDLE;
                const VkResult result = enumDevs && getProps ? enumDevs(inst, &count, &dev) : VK_ERROR_INITIALIZATION_FAILED;
                if ((result == VK_SUCCESS || result == VK_INCOMPLETE) && count > 0 && dev) {
                    VkPhysicalDeviceProperties props{};
                    getProps(dev, &props);
                    if (outVendorId) *outVendorId = props.vendorID;
                    if (outApiVersion) *outApiVersion = props.apiVersion;
                    name = props.deviceName;
                }
                if (destroyInst) destroyInst(inst, nullptr);
            }
        }
    }
    dlclose(sysVk);
    return name;
}

static bool isAdreno720(const std::string& raw) {
    std::string lower;
    lower.reserve(raw.size());
    for (char c : raw)
        lower.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
    size_t pos = lower.find("adreno");
    if (pos == std::string::npos) return false;
    pos += 6;
    while (pos < lower.size() && !std::isdigit(static_cast<unsigned char>(lower[pos]))) ++pos;
    return lower.compare(pos, 3, "720") == 0 &&
        (pos + 3 == lower.size() || !std::isdigit(static_cast<unsigned char>(lower[pos + 3])));
}
#endif

extern "C" void re2LoadCustomVulkanDriver(const char* tempDir) {
#ifdef RE2_ADRENOTOOLS
    const char* turboEnv = std::getenv("RE2_ADRENO_TURBO");
    if (turboEnv && std::atoi(turboEnv) != 0) {
        adrenotools_set_turbo(true);
        __android_log_print(ANDROID_LOG_INFO, "RE2Recomp", "Adreno turbo clocks enabled (adrenotools_set_turbo)");
    }
    uint32_t vendorId = 0;
    std::string detectedGpu = readKgslModel();
    std::string vkGpu = querySystemVulkanGpu(&vendorId, nullptr);
    if (detectedGpu.empty()) detectedGpu = vkGpu;
    const bool targetGpu = (vendorId == 0 || vendorId == 0x5143) &&
        (isAdreno720(detectedGpu) || isAdreno720(vkGpu));
    if (!detectedGpu.empty()) std::snprintf(g_vk_gpu, sizeof(g_vk_gpu), "%s", detectedGpu.c_str());

    Dl_info dli{};
    if (!dladdr(reinterpret_cast<const void*>(&re2LoadCustomVulkanDriver), &dli) || !dli.dli_fname) return;
    std::string hooks(dli.dli_fname);
    auto slash = hooks.rfind('/');
    if (slash == std::string::npos) return;
    hooks.resize(slash + 1);

    std::string drvDir, drvLib;
    const char* extDir = std::getenv("RE2_VK_DRIVER_DIR");
    const char* extLib = std::getenv("RE2_VK_DRIVER_LIB");
    const char* extName = std::getenv("RE2_VK_DRIVER_NAME");
    bool isCustom = (extDir && *extDir && extLib && *extLib);

    if (isCustom) {
        drvDir = extDir;
        drvLib = extLib;
    } else {
        const char* mode = std::getenv("RE2_VK_DRIVER");
        if (!mode || !*mode) mode = "auto";
        if (std::strcmp(mode, "system") == 0) {
            setSummary("Vulkan driver: System (manual, gpu='%s')", detectedGpu.c_str());
            return;
        }
        std::string bundled = hooks + "libvulkan_turnip.so";
        if (access(bundled.c_str(), R_OK) != 0) {
            setSummary("Vulkan driver: System (no bundled Turnip, gpu='%s')", detectedGpu.c_str());
            return;
        }
        if (std::strcmp(mode, "turnip") == 0) {
            drvDir = hooks;
            drvLib = "libvulkan_turnip.so";
        } else {
            if (!targetGpu || android_get_device_api_level() < 34) {
                setSummary("Vulkan driver: System (auto, gpu='%s')", detectedGpu.c_str());
                return;
            }
            drvDir = hooks;
            drvLib = "libvulkan_turnip.so";
        }
    }

    // R3 A710/A720/A722 test release recommends sysmem (rather than GMEM).
    // Only tune the bundled driver on this target GPU, never override a user's env.
    const bool addedSysmem = !isCustom && targetGpu && !std::getenv("TU_DEBUG")
        && setenv("TU_DEBUG", "sysmem", 0) == 0;
    if (!isCustom && targetGpu) {
        const char* debug = std::getenv("TU_DEBUG");
        __android_log_print(ANDROID_LOG_INFO, "RE2Recomp", "Adreno 720 Turnip R3: TU_DEBUG=%s", debug ? debug : "");
    }
    if (!drvDir.empty() && drvDir.back() != '/') drvDir += '/';
    void* h = adrenotools_open_libvulkan(RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM,
        tempDir && *tempDir ? tempDir : nullptr, hooks.c_str(), drvDir.c_str(), drvLib.c_str(), nullptr, nullptr);
    if (!h && isCustom) {
        std::string fullPath = drvDir + drvLib;
        h = dlopen(fullPath.c_str(), RTLD_NOW | RTLD_LOCAL);
    }
    if (h) {
        void* fn = dlsym(h, "vkGetInstanceProcAddr");
        std::string devName;
        uint32_t adapterVendor = 0;
        if (fn && probeVulkanDriverHasAdapter(fn, &devName, &adapterVendor)) {
            std::string devLower;
            for (char c : devName) devLower.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
            if (!isCustom && (devLower.find("turnip") == std::string::npos ||
                    (targetGpu && (!isAdreno720(devName) || adapterVendor != 0x5143)))) {
                dlclose(h);
                if (addedSysmem) unsetenv("TU_DEBUG");
                setSummary("Vulkan driver: System fallback (Turnip hook fell back to '%s', gpu='%s')",
                    devName.empty() ? drvLib.c_str() : devName.c_str(), detectedGpu.c_str());
                return;
            }
            g_vk_gipa = fn;
            if (isCustom) {
                std::string full = drvDir + drvLib;
                setSummary("Vulkan driver: Custom '%s' (%s, gpu='%s')",
                    (extName && *extName) ? extName : drvLib.c_str(),
                    full.c_str(), detectedGpu.c_str());
            } else {
                setSummary("Vulkan driver: Banners Turnip 27.0.0 R3 ('%s', gpu='%s')",
                    devName.empty() ? drvLib.c_str() : devName.c_str(), detectedGpu.c_str());
            }
        } else {
            dlclose(h);
            setSummary("Vulkan driver: System fallback (0 adapters for %s, gpu='%s')", drvLib.c_str(), detectedGpu.c_str());
        }
    } else {
        setSummary("Vulkan driver: System fallback (adrenotools failed for %s, gpu='%s')", drvLib.c_str(), detectedGpu.c_str());
    }
    if (!g_vk_gipa && addedSysmem) unsetenv("TU_DEBUG");
#else
    (void)tempDir;
    setSummary("Vulkan driver: System (libadrenotools disabled)", "");
#endif
}
