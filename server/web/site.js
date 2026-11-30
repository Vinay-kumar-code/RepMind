"use strict";

const metrics = {
  walk_steps: "Walking steps",
  run_meters: "Running distance",
  pushups: "Push-ups",
  squats: "Squats",
  active_minutes: "Workout minutes"
};
const statuses = {upcoming: "Upcoming", open: "Open", closed: "Finished"};
const number = new Intl.NumberFormat();
const date = new Intl.DateTimeFormat(undefined, {dateStyle: "medium", timeStyle: "short"});

function node(tag, text, className) {
  const element = document.createElement(tag);
  if (text !== undefined) element.textContent = text;
  if (className) element.className = className;
  return element;
}

function formatScore(metric, score) {
  return metric === "run_meters" ? number.format(score / 1000) + " km" : number.format(score);
}

async function api(path, options) {
  const response = await fetch("/api/v1" + path, options);
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || "Could not complete the request.");
  return data;
}

function options(select) {
  Object.entries(metrics).forEach(([key, label]) => {
    const option = node("option", label);
    option.value = key;
    select.append(option);
  });
}

function profileLink(row) {
  const link = node("a", row.name);
  link.href = "/?profile=" + encodeURIComponent(row.id) + "#public-profile";
  return link;
}

function scoreboard(target, board, metric, loadPage) {
  target.replaceChildren();
  if (board.results.length === 0) target.append(node("p", "No scores have been shared on this page."));
  else {
    const table = node("table");
    const header = table.createTHead().insertRow();
    ["Rank", "Profile", metrics[metric]].forEach(label => header.append(node("th", label)));
    const body = table.createTBody();
    board.results.forEach(entry => {
      const row = body.insertRow();
      row.insertCell().textContent = entry.rank;
      row.insertCell().append(profileLink(entry));
      row.insertCell().textContent = formatScore(metric, entry.score);
    });
    target.append(table);
  }
  if (board.page > 1 || board.total > 25) {
    const actions = node("div", undefined, "actions");
    const prev = node("button", "Previous", "secondary");
    const next = node("button", "Next", "secondary");
    prev.disabled = board.page <= 1;
    next.disabled = board.page * 25 >= board.total;
    prev.addEventListener("click", () => loadPage(board.page - 1));
    next.addEventListener("click", () => loadPage(board.page + 1));
    actions.append(prev, node("span", "Page " + board.page), next);
    target.append(actions);
  }
}

function challengeLine(event) {
  const article = node("article", undefined, "competition");
  article.append(node("div", statuses[event.status], "status"), node("h3", event.title));
  if (event.description) article.append(node("p", event.description));
  article.append(
    node("p", metrics[event.metric] + " · Goal " + formatScore(event.metric, event.target)),
    node("p", date.format(new Date(event.starts_at)) + " to " + date.format(new Date(event.ends_at)), "details")
  );
  return article;
}

async function showCompetitions(container, onSelect) {
  try {
    const {competitions} = await api("/competitions");
    if (!competitions.length) {
      container.replaceChildren(node("p", "There are no published competitions yet."));
      return;
    }
    const order = {open: 0, upcoming: 1, closed: 2};
    competitions.sort((left, right) => order[left.status] - order[right.status]);
    container.replaceChildren(...competitions.map(event => {
      const item = challengeLine(event);
      if (onSelect) {
        const button = node("button", "View standings", "secondary");
        button.addEventListener("click", () => onSelect(event.id, 1));
        item.append(button);
      }
      return item;
    }));
  } catch (error) {
    container.replaceChildren(node("p", error.message));
  }
}

if (document.getElementById("community")) {
  const select = document.getElementById("leaderboard-metric");
  const globalResults = document.getElementById("leaderboard-results");
  const challengeDetail = document.getElementById("competition-detail");
  const list = document.getElementById("competition-list");
  options(select);
  let leaderboardRequest = 0;
  let challengeRequest = 0;
  async function loadLeaderboard(page = 1) {
    const request = ++leaderboardRequest;
    const metric = select.value;
    try {
      const board = await api("/leaderboard?metric=" + encodeURIComponent(metric) + "&page=" + page);
      if (request === leaderboardRequest) scoreboard(globalResults, board, metric, loadLeaderboard);
    } catch (error) {
      if (request === leaderboardRequest) globalResults.replaceChildren(node("p", error.message));
    }
  }
  async function loadCompetition(id, page = 1) {
    const request = ++challengeRequest;
    challengeDetail.hidden = false;
    try {
      const result = await api("/competitions/" + encodeURIComponent(id) + "?page=" + page);
      if (request !== challengeRequest) return;
      const heading = node("h3", result.competition.title + " standings");
      heading.tabIndex = -1;
      const board = node("div");
      scoreboard(board, result, result.competition.metric, next => loadCompetition(id, next));
      challengeDetail.replaceChildren(heading, board);
      heading.focus();
    } catch (error) {
      if (request === challengeRequest) challengeDetail.replaceChildren(node("p", error.message));
    }
  }
  select.addEventListener("change", () => loadLeaderboard());
  loadLeaderboard();
  showCompetitions(list, loadCompetition);

  const profile = new URLSearchParams(location.search).get("profile");
  if (profile) {
    const target = document.getElementById("public-profile");
    target.hidden = false;
    api("/profiles/" + encodeURIComponent(profile)).then(result => {
      document.getElementById("profile-title").textContent = result.name;
      const info = document.getElementById("profile-metrics");
      Object.entries(result.metrics).forEach(([key, value]) => {
        const rank = result.ranks[key];
        info.append(node("p", metrics[key] + " · " + formatScore(key, value) + (rank ? " · Rank " + rank : "")));
      });
      if (result.competitions.length) {
        info.append(node("h3", "Competition results"));
        result.competitions.forEach(entry => {
          const rank = entry.rank ? " · Rank " + entry.rank : "";
          info.append(node("p", entry.title + " · " + formatScore(entry.metric, entry.score) + rank));
        });
      }
    }).catch(error => document.getElementById("profile-metrics").replaceChildren(node("p", error.message)));
  }
}

if (document.getElementById("administration")) {
  const form = document.getElementById("competition-form");
  const list = document.getElementById("published-list");
  const status = document.getElementById("form-status");
  const submit = form.querySelector("button");
  options(document.getElementById("admin-metric"));
  showCompetitions(list);
  form.addEventListener("submit", async event => {
    event.preventDefault();
    submit.disabled = true;
    status.textContent = "Publishing…";
    const data = new FormData(form);
    try {
      const result = await api("/admin/competitions", {
        method: "POST",
        headers: {"Content-Type": "application/json", "Authorization": "Bearer " + data.get("token").trim()},
        body: JSON.stringify({
          title: data.get("title"), description: data.get("description"), metric: data.get("metric"),
          target: Number(data.get("target")), starts_at: new Date(data.get("starts")).toISOString(),
          ends_at: new Date(data.get("ends")).toISOString()
        })
      });
      status.textContent = result.title + " published.";
      form.reset();
      showCompetitions(list);
    } catch (error) {
      status.textContent = error.message;
    } finally {
      submit.disabled = false;
    }
  });
}
