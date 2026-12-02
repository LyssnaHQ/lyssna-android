export const rpc = async <T>(command: string, args?: Record<string, unknown>): Promise<T> => {
  if (command === "open_link" && typeof args?.url === "string") {
    window.LyssnaAndroid?.openLink(args.url);
  }
  return undefined as T;
};

export const subscribe = async () => () => {};
