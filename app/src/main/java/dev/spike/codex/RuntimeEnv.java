package dev.spike.codex;

import java.io.File;
import java.nio.file.Files;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** All paths are private. Each process inherits a snapshot of its active tool slot. */
final class RuntimeEnv {
    static final String PYTEST_SHA = "fa21c848ed85f30c58a3670a5509a9cdfaea310985dee114c194b888f71993b0";

    static void installTests(File base, NativeKit.AssetSource assets) throws Exception {
        File archive = new File(base, "pytest.zip");
        if (!archive.isFile() || Files.isSymbolicLink(archive.toPath())
                || !PYTEST_SHA.equals(RuntimeLayer.hash(archive))) {
            try (java.io.InputStream in = assets.open("pytest.zip")) {
                byte[] data = NativeKit.read(in, 3 * 1024 * 1024);
                RuntimeLayer.check(PYTEST_SHA.equals(RuntimeLayer.hash(data)), "内置 pytest 校验失败");
                NativeKit.put(archive, data);
            }
        }
        NativeKit.putIfChanged(new File(base, "shell-env.sh"),
                "pytest() { python3 -m pytest \"$@\"; }\n".getBytes(StandardCharsets.UTF_8));
    }

    private static final String BOOTSTRAP =
            String.join(
                    "\n",
                    "import os, sys, site",
                    "",
                    "def _configure():",
                    "    env = os.environ",
                    "    packages = env.get('PC_PY_SITE', '')",
                    "    binary = os.path.dirname(os.path.abspath(sys.executable))",
                    "    args = sys.orig_argv[1:]",
                    "    module = args[args.index('-m')+1:][:1] if '-m' in args and sys.argv[0:1]==['-m'] else []",
                    "    # This offline snapshot ships pip separately and omits ensurepip.",
                    "    if module == ['venv'] and '--without-pip' not in sys.argv:",
                    "        sys.argv.insert(1,'--without-pip')",
                    "    venv = env.get('VIRTUAL_ENV')",
                    "    if not venv:",
                    "        for root in (sys.prefix, binary, os.path.dirname(binary)):",
                    "            if os.path.isfile(os.path.join(root, 'pyvenv.cfg')):",
                    "                venv = root",
                    "                break",
                    "    if venv or sys.prefix != sys.base_prefix:",
                    "        venv = os.path.abspath(venv or sys.prefix)",
                    "        for key in"
                            + " ('PIP_TARGET','PIP_PREFIX','PIP_USER','PYTHONUSERBASE','PYTHONHOME','PC_PY_SITE'):",
                    "            env.pop(key, None)",
                    "        if env.get('PIP_CONFIG_FILE') == os.devnull:",
                    "            env.pop('PIP_CONFIG_FILE')",
                    "        # The bundled pip launcher calls the installed interpreter directly.",
                    "        # Supply the venv prefix to sysconfig even for that entry point.",
                    "        sys.prefix = sys.exec_prefix = venv",
                    "        paths = [x for x in env.get('PYTHONPATH','').split(os.pathsep) if x"
                            + " and x != packages]",
                    "        env['PYTHONPATH'] = os.pathsep.join(paths)",
                    "        fallback = env.get('PC_PIP_PATH','').split(os.pathsep)",
                    "        sys.path[:] = [x for x in sys.path if x != packages and x not in"
                            + " fallback]",
                    "        for path in site.getsitepackages([venv]):",
                    "            if os.path.isdir(path) and path not in sys.path:",
                    "                site.addsitedir(path)",
                    "        sys.path.extend(x for x in fallback if x)",
                    "    elif packages:",
                    "        # Keep the shell and unrelated Python children free of pip overrides.",
                    "        if module == ['pip'] and not any(x.split('=')[0] in ('--prefix','--user','--root','--target','-t') for x in args):",
                    "            env.setdefault('PIP_TARGET', packages)",
                    "",
                    "    bundle = os.path.join(os.path.dirname(os.path.dirname(__file__)), 'pytest.zip')",
                    "    if os.path.isfile(bundle) and bundle not in sys.path: sys.path.append(bundle)",
                    "_configure()",
                    "del _configure");

    static void install(File base) throws IOException {
        File dir = RuntimeLayer.privateDir(new File(base, "python-bootstrap"));
        NativeKit.putIfChanged(
                new File(dir, "sitecustomize.py"), BOOTSTRAP.getBytes(StandardCharsets.UTF_8));
    }

    static void apply(
            Map<String, String> e, File base, File core, File dyn, File slot, boolean china) {
        try {
            String cwd = new File(e.getOrDefault("PWD", base.getPath())).getCanonicalPath();
            String key = RuntimeLayer.hash(cwd.getBytes(StandardCharsets.UTF_8));
            apply(
                    e,
                    base,
                    core,
                    dyn,
                    slot,
                    china,
                    new File(base, "python-projects/" + key + "/A/site"));
        } catch (Exception badPath) {
            throw new IllegalArgumentException("Python 工作目录无效", badPath);
        }
    }

    static void apply(
            Map<String, String> e,
            File base,
            File core,
            File dyn,
            File slot,
            boolean china,
            File packages) {
        e.put("BASH_ENV", new File(base, "shell-env.sh").getPath());
        String ca = new File(base, "roots.pem").getPath();
        // The upstream make defaults to a Termux-only shell even if SHELL is exported.
        e.put("GNUMAKEFLAGS", "SHELL=/system/bin/sh");
        String prefix = slot + "/node";
        File cli = new File(prefix + "/lib/node_modules/npm/bin");
        if (!new File(cli, "npm-cli.js").isFile()) cli = new File(core, "npm/bin");
        String venv = e.getOrDefault("VIRTUAL_ENV", "");
        File pwd = new File(e.getOrDefault("PWD", base.getPath()));
        if (venv.isEmpty() && new File(pwd, "pyvenv.cfg").isFile()) {
            venv = pwd.getAbsolutePath();
            e.put("VIRTUAL_ENV", venv);
        }
        for (String k :
                new String[] {
                    "PIP_TARGET",
                    "PIP_PREFIX",
                    "PIP_USER",
                    "PYTHONUSERBASE",
                    "PC_PY_SITE",
                    "PYTHONHOME"
                }) e.remove(k);
        String managers = slot + "/manager:" + core + "/pip";
        e.put("PC_PIP_PATH", managers);
        // activate unsets PYTHONHOME. The relocated interpreter still needs its encodings.
        String paths =
                base
                        + "/python-bootstrap:"
                        + dyn
                        + ":"
                        + core
                        + "/python/lib/python3.14:"
                        + managers;
        if (venv.isEmpty()) {
            e.put("PYTHONHOME", core + "/python");
            e.put("PYTHONUSERBASE", new File(packages.getParentFile(), "user").getPath());
            e.put("PC_PY_SITE", packages.getPath());
            paths += ":" + packages;
        }
        e.put("PYTHONPATH", paths);
        e.put("PYTHONDONTWRITEBYTECODE", "1");
        e.put("PYTHONNOUSERSITE", "1");
        e.put("PYTHONUTF8", "1");
        e.put("SSL_CERT_FILE", ca);
        e.put("PIP_CERT", ca);
        e.put("PIP_CONFIG_FILE", "/dev/null");
        e.put("PIP_DISABLE_PIP_VERSION_CHECK", "1");
        e.put("PIP_ONLY_BINARY", ":all:");
        e.put("PIP_NO_COMPILE", "1");
        e.put("PIP_CACHE_DIR", base + "/packages/pip");
        e.put(
                "PIP_INDEX_URL",
                china ? "https://pypi.tuna.tsinghua.edu.cn/simple" : "https://pypi.org/simple");
        e.put("NODE_PATH", prefix + "/lib/node_modules");
        e.put("NODE_EXTRA_CA_CERTS", ca);
        e.put("NPM_CONFIG_CAFILE", ca);
        e.put("NPM_CONFIG_PREFIX", prefix);
        e.put("NPM_CONFIG_CACHE", base + "/packages/npm");
        e.put("NPM_CONFIG_USERCONFIG", slot + "/.npmrc");
        e.put(
                "NPM_CONFIG_REGISTRY",
                china ? "https://registry.npmmirror.com/" : "https://registry.npmjs.org/");
        e.put("NPM_CONFIG_BIN_LINKS", "false");
        e.put("NPM_CONFIG_SCRIPT_SHELL", "/system/bin/sh");
        e.put("NPM_CONFIG_IGNORE_SCRIPTS", "true");
        e.put("NPM_CONFIG_AUDIT", "false");
        e.put("NPM_CONFIG_FUND", "false");
        e.put("NPM_CONFIG_UPDATE_NOTIFIER", "false");
        e.put("PC_NPM_CLI", cli + "/npm-cli.js");
        e.put("PC_NPX_CLI", cli + "/npx-cli.js");
    }
}
