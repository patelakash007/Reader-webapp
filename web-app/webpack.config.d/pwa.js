// Strict CSP compliance: never emit eval-based devtools (script-src 'self').
config.devtool = false;
if (Array.isArray(config.plugins)) {
    config.plugins = config.plugins.filter(function (plugin) {
        const name = plugin && plugin.constructor && plugin.constructor.name;
        return name !== 'EvalDevToolModulePlugin' && name !== 'EvalSourceMapDevToolPlugin';
    });
}

// GitHub Pages subpath (/Reader-webapp/) & root (/) portability.
// Guarded so karma-webpack (where config.output is undefined) is left untouched.
if (config.output) {
    config.output.publicPath = 'auto';
}
