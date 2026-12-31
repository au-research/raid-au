/**
 * Finds values that the deployment sets in an environment variable and that
 * disagree with public/app-config.json.
 *
 * public/app-config.json is the single source of truth: the Astro pages read
 * raidEnv, appUrl and siteUrl straight from it. An environment variable that
 * names a different value means the wrong file was used, for example the
 * committed demo file in a build for another environment. The build stops
 * instead of publishing that environment's pages with the wrong values.
 *
 * Pure function so it can be tested without reading files or exiting.
 */

// file key -> environment variable that the pipeline may set for the same value
export const CONFLICT_CHECKED_VALUES = {
  apiEndpoint: 'API_ENDPOINT',
  iamEndpoint: 'IAM_ENDPOINT',
  iamClientId: 'IAM_CLIENT_ID',
  raidDumperClientId: 'RAID_DUMPER_CLIENT_ID',
  raidEnv: 'RAID_ENV',
};

// Ignore surrounding whitespace and trailing slashes, which do not change the value.
function normalise(value) {
  return String(value).trim().replace(/\/+$/, '');
}

/**
 * @param {Record<string, unknown>} fileConfig  parsed public/app-config.json
 * @param {Record<string, string | undefined>} env  usually process.env
 * @returns {{ key: string, envVar: string, fileValue: string, envValue: string }[]}
 */
export function findConfigConflicts(fileConfig, env) {
  const conflicts = [];
  for (const [key, envVar] of Object.entries(CONFLICT_CHECKED_VALUES)) {
    const fileValue = fileConfig?.[key];
    const envValue = env?.[envVar];
    if (fileValue === undefined || fileValue === null || fileValue === '') continue;
    if (envValue === undefined || envValue === '') continue;
    if (normalise(fileValue) !== normalise(envValue)) {
      conflicts.push({ key, envVar, fileValue: String(fileValue), envValue });
    }
  }
  return conflicts;
}

export function describeConfigConflicts(conflicts) {
  const lines = [
    'Error: public/app-config.json disagrees with the environment:',
    ...conflicts.map(
      (c) => `  - ${c.key}: the file says "${c.fileValue}", ${c.envVar} says "${c.envValue}"`
    ),
    'The file is the source of truth for the landing pages. Either the wrong file was used',
    '(for example the committed demo file), or the file is out of date for this environment.',
    "Copy this environment's app-config.json into public/ or correct the variable.",
  ];
  return lines.join('\n');
}
