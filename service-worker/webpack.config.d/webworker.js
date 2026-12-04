// Service worker bundle runs in ServiceWorkerGlobalScope (no window/document).
config.target = 'webworker';
config.devtool = false;
if (Array.isArray(config.plugins)) {
    config.plugins = config.plugins.filter(function (plugin) {
        const name = plugin && plugin.constructor && plugin.constructor.name;
        return name !== 'EvalDevToolModulePlugin' && name !== 'EvalSourceMapDevToolPlugin';
    });
}
