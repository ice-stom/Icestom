import { api } from './api.js';
import { byId, el, empty, modal, replace, toast } from './dom.js';

export function createRunPane(ctx) {
    const definitionList = byId('definition-list');
    const eventList = byId('event-list');

    // id -> { key, node, update }. Cards are reused so typing survives state pushes.
    const cards = new Map();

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
                text: 'New instance',
                onClick: (click) => instanceEvent(click.currentTarget, definition),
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

    async function instanceEvent(button, definition) {
        button.disabled = true;

        try {
            await api.createInstance(definition.name);
            toast(`Created an instance of ${definition.title || definition.name}.`, 'good');
        } catch (error) {
            toast(error.message, 'error');
        } finally {
            button.disabled = false;
        }
    }

    async function startEvent(event, readInputs) {
        const players = ctx.getState()?.players ?? [];

        if (players.length === 0) {
            toast('Nobody is online to take part.', 'error');
            return;
        }

        const sheet = signupsOf({ name: event.definition });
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
            title: `Start ${event.name}`,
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
            await api.startInstance(event.id, participants, readInputs());
            toast(`Started ${event.name}.`, 'good');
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
        const events = ctx.getState()?.instances ?? [];
        const ids = new Set(events.map((event) => event.id));

        for (const id of cards.keys()) {
            if (!ids.has(id)) cards.delete(id);
        }

        if (events.length === 0) {
            replace(eventList, empty('No event instances. Create one from the left.'));
            return;
        }

        reconcile(eventList, events.map(cardFor));
    }

    // Only moves what is out of place: re-inserting a focused field would blur it.
    function reconcile(parent, nodes) {
        nodes.forEach((node, index) => {
            if (parent.children[index] !== node) parent.insertBefore(node, parent.children[index] ?? null);
        });

        while (parent.children.length > nodes.length) parent.lastElementChild.remove();
    }

    function cardFor(event) {
        // A pending card only needs rebuilding if its fields change, not their values
        const key = event.started
            ? JSON.stringify(event)
            : JSON.stringify([event.name, (event.inputs ?? []).map(({ value, ...field }) => field)]);

        let card = cards.get(event.id);

        if (!card || card.key !== key) {
            card = { key, ...(event.started ? { node: runningCard(event) } : pendingCard(event)) };
            cards.set(event.id, card);
        }

        card.update?.(event);

        return card.node;
    }

    function eventShell(event, actions, body) {
        return el('div', { class: 'card' }, [
            el('div', { class: 'card-head' }, [
                el('div', {}, [
                    el('h3', { class: 'card-title', text: event.name }),
                    el('p', { class: 'card-sub', text: event.id }),
                ]),
                el('div', { class: 'card-actions' }, [
                    ...actions,
                    el('button', {
                        class: 'button button-danger button-small',
                        text: 'Cancel',
                        onClick: () => cancelEvent(event),
                    }),
                ]),
            ]),
            el('div', { style: 'margin-top:12px' }, body),
        ]);
    }

    function pendingCard(event) {
        const fields = new Map();

        // Unsaved edits: these are not overwritten by state pushes
        const dirty = new Set();

        const readInputs = () => Object.fromEntries([...fields].map(([name, field]) => [name, field.value]));

        const rows = (event.inputs ?? []).map((input) => {
            const field = inputField(input);
            fields.set(input.key, field);

            field.addEventListener('input', () => dirty.add(input.key));
            field.addEventListener('change', async () => {
                dirty.add(input.key);
                const sent = field.value;

                try {
                    await api.setInputs(event.id, { [input.key]: sent });
                    if (field.value === sent) dirty.delete(input.key);
                } catch (error) {
                    toast(error.message, 'error');
                }
            });

            return el('label', { class: 'field' }, [
                el('span', { text: input.label || input.key }),
                field,
                input.description ? el('span', { class: 'field-hint', text: input.description }) : null,
            ]);
        });

        const start = el('button', {
            class: 'button button-primary button-small',
            text: 'Start',
            onClick: () => startEvent(event, readInputs),
        });

        const node = eventShell(event, [start], [
            el('p', { class: 'field-hint', text: `Not started. Instance of ${event.definition}.` }),
            ...rows,
        ]);

        const update = (next) => {
            for (const input of next.inputs ?? []) {
                const field = fields.get(input.key);

                if (!dirty.has(input.key) && field !== document.activeElement) {
                    field.value = input.value ?? '';
                }
            }
        };

        return { node, update };
    }

    function inputField(input) {
        if (input.type === 'boolean') {
            return el('select', {}, [
                el('option', { value: '', text: 'Choose…' }),
                el('option', { value: 'true', text: 'Yes' }),
                el('option', { value: 'false', text: 'No' }),
            ]);
        }

        if (input.type === 'track') {
            const tracks = ctx.getBootstrap()?.tracks ?? [];

            return el('select', {}, [
                el('option', { value: '', text: 'Choose a track…' }),
                ...tracks.map((track) => el('option', { value: track, text: track })),
            ]);
        }

        const numeric = ['double', 'float', 'integer', 'long', 'number'].includes(input.type);

        return el('input', {
            type: numeric ? 'number' : 'text',
            step: numeric ? (['integer', 'long'].includes(input.type) ? '1' : 'any') : null,
        });
    }

    function runningCard(event) {
        const stages = event.stages.length === 0
            ? [el('p', { class: 'field-hint', text: 'Starting up, no stages yet.' })]
            : event.stages.map((stage) => stageCard(event, stage));

        return eventShell(event, [], stages);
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
            title: 'Cancel this instance?',
            body: el('p', { text: event.started
                    ? `${event.name} will stop immediately and everyone taking part goes back to spawn.`
                    : `This unstarted instance of ${event.name} will be discarded.` }),
            confirmLabel: 'Cancel instance',
        });

        if (!confirmed) return;

        try {
            await api.cancelInstance(event.id);
            toast('Instance cancelled.', 'good');
        } catch (error) {
            toast(error.message, 'error');
        }
    }

    return { render };
}