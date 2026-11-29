import { api } from './api.js';
import { byId, el, empty, modal, replace, toast } from './dom.js';

export function createRunPane(ctx) {
    const definitionList = byId('definition-list');
    const eventList = byId('event-list');

    function render() {
        renderDefinitions();
        renderEvents();
    }

    function renderDefinitions() {
        const definitions = ctx.getBootstrap()?.definitions ?? [];

        if (definitions.length === 0) {
            replace(definitionList, empty('No event definitions yet. Build one in the Build tab.'));
            return;
        }

        replace(definitionList, definitions.map(definitionCard));
    }

    function definitionCard(definition) {
        const actions = [
            el('button', {
                class: 'button button-primary button-small',
                text: 'Start',
                onClick: () => startEvent(definition),
            }),
        ];

        if (definition.editable) {
            actions.push(el('button', {
                class: 'button button-small',
                text: 'Edit',
                onClick: () => ctx.openInBuilder(definition),
            }));
        }

        actions.push(el('button', {
            class: 'button button-danger button-small',
            text: 'Delete',
            onClick: () => deleteDefinition(definition),
        }));

        return el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [
                el('div', {}, [
                    el('h3', { class: 'card-title', text: definition.title || definition.name }),
                    el('p', { class: 'card-sub', text: definition.name }),
                ]),
                el('div', { class: 'card-actions' }, actions),
            ]),
            definition.editable
                ? null
                : el('p', { class: 'field-hint', text: 'Hand written, so it can be run but not edited here.' }),
            signupsBlock(definition),
        ]);
    }

    function signupsOf(definition) {
        return ctx.getState()?.signups?.[definition.name] ?? { open: false, drivers: [], reserves: [] };
    }

    function signupsBlock(definition) {
        const sheet = signupsOf(definition);
        const signed = sheet.drivers.length + sheet.reserves.length;

        return el('div', { class: 'stage' }, [
            el('div', { class: 'stage-head' }, [
                el('span', { class: 'stage-name', text: 'Sign-ups' }),
                el('span', { class: `pill ${sheet.open ? '' : 'is-idle'}`, text: sheet.open ? 'open' : 'closed' }),
            ]),
            signupList(definition, 'Drivers', sheet.drivers),
            signupList(definition, 'Reserves', sheet.reserves),
            el('p', { class: 'field-hint', text: `Players sign up in game with /event sign ${definition.name} or /event reserve ${definition.name}.` }),
            el('div', { class: 'stage-transitions' }, [
                smallButton(sheet.open ? 'Close sign-ups' : 'Open sign-ups', () => editSignups(definition, sheet.open ? 'close' : 'open')),
                signed > 0 ? smallButton('Clear', () => clearSignups(definition), { danger: true }) : null,
            ]),
        ]);
    }

    function signupList(definition, label, players) {
        return el('div', { class: 'stage-players' }, [
            `${label} (${players.length}): `,
            ...players.map((player) => el('span', { class: 'player-chip' }, [
                player.online ? player.name : `${player.name} (offline)`,
                ' ',
                el('button', {
                    class: 'button button-small button-danger',
                    text: '×',
                    title: `Remove ${player.name}`,
                    'aria-label': `Remove ${player.name}`,
                    onClick: () => removeSignup(definition, player),
                }),
            ])),
        ]);
    }

    async function editSignups(definition, action) {
        try {
            await api.editSignups(definition.name, action);
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function clearSignups(definition) {
        const confirmed = await modal({
            title: 'Clear sign-ups?',
            body: el('p', { text: `Everyone signed up for ${definition.title || definition.name}, drivers and reserves, is taken off the list.` }),
            confirmLabel: 'Clear',
        });

        if (confirmed) await editSignups(definition, 'clear');
    }

    async function removeSignup(definition, player) {
        try {
            await api.removeSignup(definition.name, player.uuid);
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function smallButton(text, onClick, { danger = false, disabled = false, title } = {}) {
        return el('button', {
            class: `button button-small ${danger ? 'button-danger' : ''}`,
            text,
            title,
            disabled,
            onClick,
        });
    }

    async function startEvent(definition) {
        const players = ctx.getState()?.players ?? [];

        if (players.length === 0) {
            toast('Nobody is online to take part.', 'error');
            return;
        }

        const sheet = signupsOf(definition);
        const drivers = new Set(sheet.drivers.map((player) => player.uuid));
        const reserves = new Set(sheet.reserves.map((player) => player.uuid));
        const useSignups = drivers.size + reserves.size > 0;

        const rank = (player) => (drivers.has(player.uuid) ? 0 : reserves.has(player.uuid) ? 1 : 2);
        const ordered = useSignups ? [...players].sort((a, b) => rank(a) - rank(b)) : players;

        const checklist = el('div', { class: 'checklist' }, ordered.map((player) => {
            const note = player.inEvent ? 'already in an event'
                : drivers.has(player.uuid) ? 'signed up'
                : reserves.has(player.uuid) ? 'reserve'
                : null;

            return el('label', {}, [
                el('input', {
                    type: 'checkbox',
                    value: player.uuid,
                    checked: !player.inEvent && (!useSignups || rank(player) < 2),
                }),
                el('span', { text: player.name }),
                note ? el('span', { class: 'busy', text: note }) : null,
            ]);
        }));

        const confirmed = await modal({
            title: `Start ${definition.title || definition.name}`,
            body: [
                el('p', {
                    class: 'field-hint',
                    text: useSignups
                        ? 'Everyone ticked will be pulled into the first stage, in this order. Sign-ups are ticked for you.'
                        : 'Everyone ticked will be pulled into the first stage.',
                }),
                checklist,
            ],
            confirmLabel: 'Start event',
        });

        if (!confirmed) return;

        const participants = [...checklist.querySelectorAll('input:checked')].map((input) => input.value);

        try {
            await api.runEvent(definition.name, participants);
            toast(`Started ${definition.title || definition.name}.`, 'good');
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function deleteDefinition(definition) {
        const confirmed = await modal({
            title: 'Delete this event?',
            body: el('p', { text: `${definition.name} will be removed from the server's events folder. This cannot be undone.` }),
            confirmLabel: 'Delete',
        });

        if (!confirmed) return;

        try {
            await api.deleteDefinition(definition.name);
            await ctx.refreshBootstrap();
            toast(`Deleted ${definition.name}.`, 'good');
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    function renderEvents() {
        const events = ctx.getState()?.events ?? [];

        if (events.length === 0) {
            replace(eventList, empty('Nothing is running. Start an event from the left.'));
            return;
        }

        replace(eventList, events.map(eventCard));
    }

    function eventCard(event) {
        const stages = event.stages.length === 0
            ? [el('p', { class: 'field-hint', text: 'Starting up, no stages yet.' })]
            : event.stages.map((stage) => stageCard(event, stage));

        return el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [
                el('div', {}, [
                    el('h3', { class: 'card-title', text: event.name }),
                    el('p', { class: 'card-sub', text: event.id }),
                ]),
                el('div', { class: 'card-actions' }, [
                    el('button', {
                        class: 'button button-danger button-small',
                        text: 'Cancel',
                        onClick: () => cancelEvent(event),
                    }),
                ]),
            ]),
            el('div', { style: 'margin-top:12px' }, stages),
        ]);
    }

    function stageCard(event, stage) {
        const players = stage.players.length === 0
            ? [el('span', { class: 'field-hint', text: 'Nobody here yet.' })]
            : stage.players.map((player) => el('span', { class: 'player-chip', text: player.name }));

        const transitions = stage.transitions.map((transition) =>
            el('button', {
                class: 'button button-small',
                text: transition.name,
                title: `Moves this stage to ${transition.to}`,
                onClick: (event2) => runTransition(event2.currentTarget, event, stage, transition),
            })
        );

        return el('div', { class: 'stage' }, [
            el('div', { class: 'stage-head' }, [
                el('span', { class: 'stage-name', text: stage.name }),
                stage.type ? el('span', { class: 'stage-type', text: stage.type }) : null,
                el('span', {
                    class: `pill ${stage.state ? '' : 'is-idle'}`,
                    text: stage.state ?? 'no state',
                }),
            ]),
            el('div', { class: 'stage-players' }, players),
            stage.grid ? gridBlock(event, stage) : null,
            transitions.length > 0 ? el('div', { class: 'stage-transitions' }, transitions) : null,
        ]);
    }

    function gridBlock(event, stage) {
        const { editable, drivers } = stage.grid;

        const rows = drivers.map((driver, index) => el('li', {}, [
            el('span', { text: `P${index + 1} ${driver.ghosted ? '\u{1F47B} ' : ''}${driver.name}` }),
            smallButton(driver.ghosted ? 'Unghost' : 'Ghost', () => ghost(event, stage, driver),
                { title: driver.ghosted ? `Let the other drivers see ${driver.name} again` : `Hide ${driver.name} from the other drivers` }),
            editable ? smallButton('↑', () => editGrid(event, stage, { action: 'move', participant: driver.participant, position: index }),
                { disabled: index === 0, title: `Move ${driver.name} up` }) : null,
            editable ? smallButton('↓', () => editGrid(event, stage, { action: 'move', participant: driver.participant, position: index + 2 }),
                { disabled: index === drivers.length - 1, title: `Move ${driver.name} down` }) : null,
        ]));

        return el('div', {}, [
            el('ol', { class: 'grid-list' }, rows),
            editable
                ? el('div', { class: 'stage-transitions' }, [
                    smallButton('Reverse grid', () => editGrid(event, stage, { action: 'reverse', percent: 100 })),
                    smallButton('Sort by time trial', () => editGrid(event, stage, { action: 'sort', order: 'time_trial' })),
                    smallButton('Shuffle', () => editGrid(event, stage, { action: 'sort', order: 'random' })),
                ])
                : el('p', { class: 'field-hint', text: 'The grid is locked once the countdown starts.' }),
        ]);
    }

    async function ghost(event, stage, driver) {
        try {
            await api.ghost(event.id, stage.name, driver.participant, !driver.ghosted);
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function editGrid(event, stage, change) {
        try {
            await api.editGrid(event.id, stage.name, change);
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    async function runTransition(button, event, stage, transition) {
        button.disabled = true;

        try {
            await api.transition(event.id, stage.name, transition.name);
            toast(`${stage.name}: ${transition.name}`, 'good');
        } catch (error) {
            button.disabled = false;
            toast(error.message, 'error');
        }
    }

    async function cancelEvent(event) {
        const confirmed = await modal({
            title: 'Cancel this event?',
            body: el('p', { text: `${event.name} will stop immediately and everyone taking part goes back to spawn.` }),
            confirmLabel: 'Cancel event',
        });

        if (!confirmed) return;

        try {
            await api.cancelEvent(event.id);
            toast('Event cancelled.', 'good');
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    return { render };
}
