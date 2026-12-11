const fs = require('fs');

function isExistingFile(filePath) {
    if (!filePath) return false;
    try {
        return fs.statSync(filePath).isFile();
    } catch (_err) {
        return false;
    }
}

const envChromeBin = (process.env.CHROME_BIN || '').trim();
if (envChromeBin) {
    process.env.CHROME_BIN = envChromeBin;
} else {
    const envChromeExecutable = (process.env.CHROME_EXECUTABLE || '').trim();
    const candidate = envChromeExecutable || '/usr/bin/google-chrome';
    if (isExistingFile(candidate)) {
        process.env.CHROME_BIN = candidate;
    } else if (candidate !== '/usr/bin/google-chrome' && isExistingFile('/usr/bin/google-chrome')) {
        process.env.CHROME_BIN = '/usr/bin/google-chrome';
    }
}

config.set({
    browsers: ['ChromeHeadlessNoSandbox'],
    customLaunchers: {
        ChromeHeadlessNoSandbox: {
            base: 'ChromeHeadless',
            flags: [
                '--no-sandbox',
                '--disable-gpu',
                '--disable-dev-shm-usage',
            ],
        },
    },
});
