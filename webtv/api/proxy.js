import { handleStreamProxyRequest } from "./_streamProxyCore.mjs";

export default async function handler(req, res) {
  return handleStreamProxyRequest(req, res, { proxyPath: "/api/proxy" });
}
