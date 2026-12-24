// Вход для рассказа телефона о наградах и заказах.
const remote = require('./phone-remote');

const LABEL = 'v1-panel-rewards';
const isTold = (b) => b && typeof b.device === 'string' && (b.rewards === null || Array.isArray(b.rewards)) && Array.isArray(b.orders) && Array.isArray(b.results);

const mountRewardsRemote = (app, { rewards, getPassword }) => remote.mountPhoneRemote(app, {
  path: '/api/rewards/remote', label: LABEL, isTold, getPassword, poll: (told) => rewards.poll(told),
});

module.exports = { mountRewardsRemote, panelKey: (password) => remote.panelKey(password, LABEL) };
