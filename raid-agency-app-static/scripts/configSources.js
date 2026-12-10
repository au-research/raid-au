/**
 * Where the build's endpoint and client settings come from.
 *
 * public/app-config.json takes precedence over environment variables (see
 * loadAppConfig.js). When both are set and differ, the environment variable is
 * silently ignored, which once sent one environment's client secret to another
 * environment's Keycloak (RAID-1109). These helpers make the values the build
 * uses, and any such conflict, visible in the build log.
 *
 * Only non-secret settings are described here. Secrets are never logged.
 */

export const FILE_LABEL = 'public/app-config.json';

/** The settings that can come from the file or from an environment variable. */
export const OVERRIDABLE_SETTINGS = [
  { key: 'apiEndpoint', env: 'API_ENDPOINT' },
  { key: 'iamEndpoint', env: 'IAM_ENDPOINT' },
  { key: 'iamClientId', env: 'IAM_CLIENT_ID' },
  { key: 'raidDumperClientId', env: 'RAID_DUMPER_CLIENT_ID' },
  { key: 'raidEnv', env: 'RAID_ENV' },
];

const isSet = (value) => value !== undefined && value !== null && value !== '';

/**
 * For each overridable setting, the value the build uses and where it came from.
 * The file wins when it has the setting, as in loadAppConfig.js.
 */
export function describeSources(fileConfig, env) {
  return OVERRIDABLE_SETTINGS.map(({ key, env: envName }) => {
    const fromFile = fileConfig[key] !== undefined && fileConfig[key] !== null;
    const envValue = env[envName];
    if (fromFile) {
      return { key, envName, value: fileConfig[key], source: FILE_LABEL };
    }
    if (isSet(envValue)) {
      return { key, envName, value: envValue, source: `environment variable ${envName}` };
    }
    return { key, envName, value: undefined, source: 'not set' };
  });
}

/** Settings where the file and an environment variable are both set but differ. */
export function findConflicts(fileConfig, env) {
  return OVERRIDABLE_SETTINGS
    .filter(({ key, env: envName }) =>
      fileConfig[key] !== undefined && fileConfig[key] !== null &&
      isSet(env[envName]) &&
      String(fileConfig[key]) !== String(env[envName]))
    .map(({ key, env: envName }) => ({
      key,
      envName,
      fileValue: fileConfig[key],
      envValue: env[envName],
    }));
}

/** The log lines that describe the values in use, and warn about conflicts. */
export function configSummaryLines(fileConfig, env) {
  const width = Math.max(...OVERRIDABLE_SETTINGS.map(({ key }) => key.length));
  const lines = ['[config] Settings in use (source in brackets):'];
  for (const { key, value, source } of describeSources(fileConfig, env)) {
    lines.push(`  ${key.padEnd(width)} : ${value === undefined ? '(not set)' : value} [${source}]`);
  }
  for (const { key, envName, fileValue, envValue } of findConflicts(fileConfig, env)) {
    lines.push(
      `[config] WARNING: ${envName} is "${envValue}" but ${FILE_LABEL} sets ${key} to "${fileValue}". ` +
      `The file takes precedence, so the environment variable is ignored.`
    );
  }
  return lines;
}
