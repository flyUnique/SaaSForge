import { LogLevel, Univer, type IUniverConfig, type PluginCtor } from '@univerjs/core';
import { FUniver } from '@univerjs/core/lib/facade';

type UniverPreset = { plugins: readonly (PluginCtor | readonly [PluginCtor, unknown])[] };

type UniverRuntimeOptions = Omit<IUniverConfig, 'locales'> & {
  locales?: unknown;
  presets?: readonly unknown[];
  plugins?: readonly unknown[];
};

/**
 * Creates a core Univer runtime without importing the aggregate presets entrypoint.
 * The aggregate package eagerly references Univer Pro packages, even when only the
 * open-source sheets core preset is used by the reporting canvas.
 */
export function createUniver(options: UniverRuntimeOptions) {
  const { presets = [], plugins = [], ...config } = options;
  const univer = new Univer({ logLevel: LogLevel.WARN, ...config } as IUniverConfig);
  const registrations = new Map<string, { plugin: PluginCtor; options?: unknown }>();

  for (const entry of presets) {
    const preset = (Array.isArray(entry) ? entry[0] : entry) as UniverPreset;
    for (const pluginEntry of preset.plugins) {
      const [plugin, pluginOptions] = Array.isArray(pluginEntry) ? pluginEntry : [pluginEntry, undefined];
      registrations.set(plugin.pluginName, { plugin, options: pluginOptions });
    }
  }
  for (const entry of plugins) {
    const [plugin, pluginOptions] = (Array.isArray(entry) ? entry : [entry, undefined]) as [PluginCtor, unknown];
    if (registrations.has(plugin.pluginName)) {
      throw new Error(`Plugin ${plugin.pluginName} already registered by presets or other ways`);
    }
    registrations.set(plugin.pluginName, { plugin, options: pluginOptions });
  }
  registrations.forEach(({ plugin, options: pluginOptions }) => univer.registerPlugin(plugin, pluginOptions));
  return { univer, univerAPI: FUniver.newAPI(univer) };
}
