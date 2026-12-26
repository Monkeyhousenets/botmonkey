// Where this copy sends its shots, in words. A private build bakes in its own name for the server and its
// own advice (build-config/config.json, see tools/write-config.js); without them the words fit anyone's.
const upper = s => s.charAt(0).toUpperCase() + s.slice(1);

function place(config = {}) {
  const server = config.server || 'your server';
  const check = config.check || 'Check your internet connection, then try again.';
  return {
    server,
    serve: config.serve || '',   // where updates and the speech model download from; empty = this copy has none
    noAddress: `It was built without the address of ${server}. Ask Claude to build it again with the address.`,
    noAnswer: `${upper(server)} didn't answer. ${check}`,
    wrongKey: `${upper(server)} turned the screenshot away because the key is wrong. Ask Claude to build BotMonkey again with the right key.`,
    notSaved: status => `${upper(server)} couldn't save the screenshot (error ${status}).`,
    noUpdate: `BotMonkey couldn't reach ${server} to check for an update.`,
    check,
    tray: `BotMonkey: tap the bubble to send a screenshot to ${server}`,
    sending: `Sending to ${server}…`,
  };
}
module.exports = { place };
